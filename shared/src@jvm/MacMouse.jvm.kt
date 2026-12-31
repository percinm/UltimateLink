package org.percin.ultimatelink

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.Structure
import org.percin.ultimatelink.protocol.PointerButton
import java.awt.MouseInfo
import java.awt.Point
import kotlin.math.abs

@Structure.FieldOrder("x", "y")
internal open class CGPoint(@JvmField var x: Double = 0.0, @JvmField var y: Double = 0.0) : Structure() {
    class ByValue(x: Double = 0.0, y: Double = 0.0) : CGPoint(x, y), Structure.ByValue
}

internal interface CGEventLib : Library {
    fun CGEventSourceCreate(state: Int): Pointer?
    fun CGEventCreateMouseEvent(source: Pointer?, type: Int, position: CGPoint.ByValue, button: Int): Pointer?
    fun CGEventSetIntegerValueField(event: Pointer, field: Int, value: Long)
    fun CGEventPost(tap: Int, event: Pointer)
    fun CFRelease(cf: Pointer)
}

/** Gönderilecek tek bir macOS fare olayı. [type]: CGEventType, [button]: CGMouseButton. */
internal data class MacMouseEvent(
    val type: Int,
    val button: Int,
    val at: Point,
    val clicks: Int,
    val number: Int,
    val dx: Int = 0,
    val dy: Int = 0,
)

/**
 * macOS fare olaylarının sırası. `Robot`'un sürükleme olayları gerçek fareninkinden farklıdır: tıklama sayısı 0, olay
 * numarası basıştan farklı, hareket miktarı boştur. Burada sürükleme, başlatan basışın sayısını ve numarasını taşır.
 */
internal class MacMouseState {
    private val held = linkedSetOf<PointerButton>()
    private var last: Point? = null
    private var number = 0
    private var clicks = 0
    private var clickedAt = Long.MIN_VALUE / 2
    private var clickedButton: PointerButton? = null
    private var clickedPoint = Point()

    fun move(to: Point): MacMouseEvent {
        val from = last ?: to
        last = to
        val button = held.firstOrNull()
        val type = if (button == null) MOVED else DRAGGED.getValue(button)
        return MacMouseEvent(type, button.code(), to, if (button == null) 0 else clicks, number, to.x - from.x, to.y - from.y)
    }

    fun press(button: PointerButton, at: Point, now: Long): MacMouseEvent {
        val again = button == clickedButton && now - clickedAt <= DOUBLE_CLICK_MS &&
            abs(at.x - clickedPoint.x) <= DOUBLE_CLICK_PX && abs(at.y - clickedPoint.y) <= DOUBLE_CLICK_PX
        clicks = if (again) clicks + 1 else 1
        clickedAt = now
        clickedButton = button
        clickedPoint = at
        number++
        last = at
        held += button
        return MacMouseEvent(DOWN.getValue(button), button.code(), at, clicks, number)
    }

    fun release(button: PointerButton, at: Point): MacMouseEvent {
        last = at
        held -= button
        return MacMouseEvent(UP.getValue(button), button.code(), at, clicks, number)
    }

    private fun PointerButton?.code() = when (this) {
        null, PointerButton.LEFT -> 0
        PointerButton.RIGHT -> 1
        PointerButton.MIDDLE -> 2
    }

    companion object {
        const val MOVED = 5
        val DOWN = mapOf(PointerButton.LEFT to 1, PointerButton.RIGHT to 3, PointerButton.MIDDLE to 25)
        val UP = mapOf(PointerButton.LEFT to 2, PointerButton.RIGHT to 4, PointerButton.MIDDLE to 26)
        val DRAGGED = mapOf(PointerButton.LEFT to 6, PointerButton.RIGHT to 7, PointerButton.MIDDLE to 27)
        const val DOUBLE_CLICK_MS = 500L
        const val DOUBLE_CLICK_PX = 4
    }
}

/** Fare olaylarını `Robot` yerine doğrudan CoreGraphics ile gönderir. Erişilebilirlik izni gerekir. */
internal class MacMouse private constructor(private val lib: CGEventLib) {
    private val state = MacMouseState()
    private val source = lib.CGEventSourceCreate(HID_SYSTEM_STATE)
    private var last = Point()
    private var postedAt = 0L

    /** Düğme olayından önce, önceki olaydan bu yana geçmesi gereken süre. */
    @Volatile
    var settleMs = SETTLE_MS

    @Synchronized
    fun move(x: Int, y: Int) = post(state.move(Point(x, y)))

    @Synchronized
    fun press(button: PointerButton) {
        settle()
        post(state.press(button, position(), now()))
    }

    @Synchronized
    fun release(button: PointerButton) {
        settle()
        post(state.release(button, position()))
    }

    /** macOS önceki olayı işlesin (`Robot` da düğme olaylarından önce bu kadar bekler). */
    private fun settle() {
        val left = settleMs - (now() - postedAt)
        if (left > 0) Thread.sleep(left)
    }

    /** Az önce taşınan konum; aradan zaman geçtiyse imlecin gerçek yeri (fiziksel fare oynamış olabilir). */
    private fun position(): Point =
        if (now() - postedAt < RECENT_MS) last else MouseInfo.getPointerInfo()?.location ?: last

    private fun post(event: MacMouseEvent) {
        val point = CGPoint.ByValue(event.at.x.toDouble(), event.at.y.toDouble())
        val native = lib.CGEventCreateMouseEvent(source, event.type, point, event.button) ?: return
        try {
            lib.CGEventSetIntegerValueField(native, FIELD_NUMBER, event.number.toLong())
            lib.CGEventSetIntegerValueField(native, FIELD_CLICKS, event.clicks.toLong())
            lib.CGEventSetIntegerValueField(native, FIELD_DELTA_X, event.dx.toLong())
            lib.CGEventSetIntegerValueField(native, FIELD_DELTA_Y, event.dy.toLong())
            lib.CGEventPost(HID_TAP, native)
        } finally {
            lib.CFRelease(native)
        }
        last = event.at
        postedAt = now()
    }

    private fun now() = System.nanoTime() / 1_000_000

    companion object {
        private const val HID_SYSTEM_STATE = 1
        private const val HID_TAP = 0
        private const val FIELD_NUMBER = 0
        private const val FIELD_CLICKS = 1
        private const val FIELD_DELTA_X = 4
        private const val FIELD_DELTA_Y = 5
        const val SETTLE_MS = 50L
        const val FAST_SETTLE_MS = 12L
        private const val RECENT_MS = 500L

        /** Mac değilse ya da JNA kullanılamıyorsa `null`: `Robot` kullanılır. */
        fun create(): MacMouse? = if (!HostOs.isMac) null else runCatching {
            MacMouse(Native.load("ApplicationServices", CGEventLib::class.java))
        }.getOrNull()
    }
}
