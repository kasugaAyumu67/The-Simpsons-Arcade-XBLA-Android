package com.simpsons.arcade

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.hypot

fun Context.dp(v: Float): Float = v * resources.displayMetrics.density

enum class Kind { STICK, BUTTON }

/**
 * Layout of the touch controls, measured from the reference screenshot (layout.jpeg, 1386 x 640 px).
 * Positions are fractions of the screen width (x) and height (y). Sizes are fractions of the screen
 * height, so the controls keep their proportions on any phone.
 */
object PadLayout {
    /** Stick ring: 88 px radius in a 640 px tall screen. */
    const val STICK_RADIUS = 88f / 640f
    /** A, B, X and Start: 56 px radius. */
    const val BUTTON_RADIUS = 56f / 640f
    /** Edit (gear) button: 22 px radius. */
    const val EDIT_RADIUS = 22f / 640f
    const val EDIT_X = 1290f / 1386f
    const val EDIT_Y = 45f / 640f
}

/** One on-screen control. Positions are fractions of the screen (0..1). */
class PadControl(
    val id: String,
    val label: String,
    val kind: Kind,
    /** XINPUT_GAMEPAD button bit sent to the game (0 for the stick). */
    val mask: Int,
    private val defX: Float,
    private val defY: Float,
    /** Button picture (res/drawable-nodpi). 0 for the stick, which is drawn with shapes. */
    val image: Int = 0,
    /** Opacity by default, from the layout screenshots. Negative: the kind's own default. */
    alphaDefault: Float = -1f,
) {
    private val defAlpha = if (alphaDefault >= 0f) alphaDefault else if (kind == Kind.STICK) 0.6f else 0.85f

    var cx = defX
    var cy = defY
    var scale = 1f    // 0.5 .. 2.0
    var alpha = defAlpha  // 0.1 .. 1.0

    fun reset() {
        cx = defX; cy = defY; scale = 1f; alpha = defAlpha
    }
}

/** Saves the layouts in SharedPreferences as JSON, one per scene. */
object LayoutStore {
    const val SCENE_MENUS = 0
    const val SCENE_LEVELS = 1
    val SCENES = listOf(SCENE_MENUS, SCENE_LEVELS)

    // v3: one layout per scene, from the reference screenshots. Older keys are not read.
    private fun key(scene: Int) = if (scene == SCENE_LEVELS) "layout_levels_v3" else "layout_menus_v3"

    /**
     * Menus (layout en los menús.png): stick bottom left; confirm (A), cancel (B) and Start at the bottom right.
     * Levels (layout en los niveles.png): stick; jump (A) and hit (X) at the bottom right, pause (Start) and coin
     * (Back) at the top right. The level buttons are drawn at half opacity, as in the screenshot.
     */
    fun defaults(scene: Int): MutableList<PadControl> {
        val stick = PadControl("stick", "Stick", Kind.STICK, 0, 282f / 2576f, 918f / 1189f)
        return if (scene == SCENE_LEVELS) mutableListOf(
            stick,
            PadControl("a", "Saltar", Kind.BUTTON, 0x1000, 2340f / 2576f, 750f / 1189f,
                R.drawable.btn_jump, alphaDefault = 0.5f),
            PadControl("x", "Golpear", Kind.BUTTON, 0x4000, 2340f / 2576f, 980f / 1189f,
                R.drawable.btn_hit, alphaDefault = 0.5f),
            PadControl("start", "Pausa", Kind.BUTTON, 0x0010, 2443f / 2576f, 135f / 1189f,
                R.drawable.btn_pause, alphaDefault = 0.5f),
            PadControl("back", "Moneda", Kind.BUTTON, 0x0020, 2450f / 2576f, 255f / 1189f,
                R.drawable.btn_coin, alphaDefault = 0.5f),
        ) else mutableListOf(
            stick,
            PadControl("a", "Confirmar", Kind.BUTTON, 0x1000, 2340f / 2576f, 978f / 1189f, R.drawable.btn_confirm),
            PadControl("b", "Cancelar", Kind.BUTTON, 0x2000, 2115f / 2576f, 976f / 1189f, R.drawable.btn_back),
            PadControl("start", "Start", Kind.BUTTON, 0x0010, 2340f / 2576f, 762f / 1189f, R.drawable.btn_start),
        )
    }

    fun load(prefs: SharedPreferences, scene: Int): MutableList<PadControl> {
        val list = defaults(scene)
        val raw = prefs.getString(key(scene), null) ?: return list
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val c = list.find { it.id == o.getString("id") } ?: continue
                c.cx = o.getDouble("cx").toFloat().coerceIn(0f, 1f)
                c.cy = o.getDouble("cy").toFloat().coerceIn(0f, 1f)
                c.scale = o.getDouble("scale").toFloat().coerceIn(0.5f, 2f)
                c.alpha = o.getDouble("alpha").toFloat().coerceIn(0.1f, 1f)
            }
        } catch (e: Exception) {
            return defaults(scene)
        }
        return list
    }

    fun save(prefs: SharedPreferences, scene: Int, list: List<PadControl>) {
        val arr = JSONArray()
        for (c in list) {
            arr.put(
                JSONObject()
                    .put("id", c.id)
                    .put("cx", c.cx.toDouble())
                    .put("cy", c.cy.toDouble())
                    .put("scale", c.scale.toDouble())
                    .put("alpha", c.alpha.toDouble())
            )
        }
        prefs.edit().putString(key(scene), arr.toString()).apply()
    }
}

/**
 * Full-screen touch layer: an analog left stick, the A, B, X and Start buttons, and a gear button
 * that opens edit mode, where each control can be dragged, resized and faded. Pad state goes to the
 * game through [sink] as XInput-style values.
 */
class TouchControls(
    context: Context,
    private val sink: (buttons: Int, lx: Int, ly: Int) -> Unit,
) : View(context) {

    private val prefs = context.getSharedPreferences("pad_layout", Context.MODE_PRIVATE)
    /** Which layout is shown: menus or levels. TODO: the game must say which scene it is in (no hook yet). */
    var scene: Int = LayoutStore.SCENE_MENUS
        set(value) {
            field = value
            controls = LayoutStore.load(prefs, value)
            selected = controls.firstOrNull { it.kind == Kind.BUTTON }
            invalidate()
        }
    var controls: MutableList<PadControl> = LayoutStore.load(prefs, LayoutStore.SCENE_MENUS)
        private set
    private val dp = context.dp(1f)
    private val gearText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
    }

    var onEditingChanged: ((Boolean) -> Unit)? = null
    var onSelectionChanged: (() -> Unit)? = null

    var selected: PadControl? = controls.firstOrNull { it.kind == Kind.BUTTON }
        set(value) {
            field = value
            onSelectionChanged?.invoke()
            invalidate()
        }

    var editing = false
        set(value) {
            if (field == value) return
            field = value
            releaseAll()
            if (!value) LayoutStore.save(prefs, scene, controls)
            onEditingChanged?.invoke(value)
            invalidate()
        }

    fun resetLayout() {
        controls.forEach { it.reset() }
        LayoutStore.save(prefs, scene, controls)
        invalidate()
    }

    // Play-mode input state
    private val buttonPointers = HashMap<Int, PadControl>()
    private var stickPointer = -1
    private var stickDx = 0f  // -1..1, right is positive
    private var stickDy = 0f  // -1..1, down is positive (screen space)
    private var lastButtons = -1
    private var lastLx = Int.MIN_VALUE
    private var lastLy = Int.MIN_VALUE

    // Edit-mode input state
    private var dragPointer = -1

    // Pictures of the buttons and the gear, decoded once and scaled when drawn.
    private val pictures = HashMap<Int, Bitmap>()

    // Drawing
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2 * dp
    }
    private val dash = Paint(stroke).apply {
        pathEffect = DashPathEffect(floatArrayOf(10 * dp, 8 * dp), 0f)
    }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val gear = RectF()

    private fun stickRadius(c: PadControl) = PadLayout.STICK_RADIUS * height * c.scale
    private fun buttonRadius(c: PadControl) = PadLayout.BUTTON_RADIUS * height * c.scale
    private fun radius(c: PadControl) = if (c.kind == Kind.STICK) stickRadius(c) else buttonRadius(c)
    private fun cxPx(c: PadControl) = c.cx * width
    private fun cyPx(c: PadControl) = c.cy * height

    private fun hit(c: PadControl, x: Float, y: Float, slop: Float = 1f) =
        hypot(x - cxPx(c), y - cyPx(c)) <= radius(c) * slop

    private fun editRadius() = PadLayout.EDIT_RADIUS * height

    private fun updateGear() {
        val cx = PadLayout.EDIT_X * width
        val cy = PadLayout.EDIT_Y * height
        val r = editRadius()
        gear.set(cx - r, cy - r, cx + r, cy + r)
    }

    /** The picture of a button, decoded once (the sources are 450 to 526 px; drawing scales them). */
    private fun picture(res: Int): Bitmap = pictures.getOrPut(res) { BitmapFactory.decodeResource(resources, res) }

    override fun onDraw(canvas: Canvas) {
        updateGear()
        fill.style = Paint.Style.FILL
        fill.color = Color.argb(if (editing) 160 else 90, 0, 0, 0)
        canvas.drawCircle(gear.centerX(), gear.centerY(), editRadius(), fill)
        paint.alpha = if (editing) 255 else 200
        gearText.textSize = gear.height() * 0.6f
        canvas.drawText("\u2699", gear.centerX(), gear.centerY() + gearText.textSize / 3f, gearText)

        for (c in controls) drawControl(canvas, c)
    }

    private fun drawControl(canvas: Canvas, c: PadControl) {
        val x = cxPx(c)
        val y = cyPx(c)
        val r = radius(c)
        val a = (c.alpha * 255).toInt()
        fill.style = Paint.Style.FILL
        stroke.style = Paint.Style.STROKE

        if (c.kind == Kind.STICK) {
            val active = stickPointer != -1
            fill.color = Color.argb(a / 2, 0, 0, 0)
            canvas.drawCircle(x, y, r, fill)
            stroke.color = Color.argb(a / 2, 255, 255, 255)
            canvas.drawCircle(x, y, r, stroke)
            val kx = x + if (active) stickDx * r * 0.6f else 0f
            val ky = y + if (active) stickDy * r * 0.6f else 0f
            fill.color = Color.argb(a / 2, 255, 255, 255)
            canvas.drawCircle(kx, ky, r * 0.42f, fill)
        } else {
            val pressed = buttonPointers.containsValue(c)
            // The pictures have no pressed state: a pressed button is drawn fully opaque and a little smaller.
            val k = if (pressed) 0.94f else 1f
            if (c.image != 0) {
                paint.alpha = if (pressed) 255 else a
                val half = r * k
                canvas.drawBitmap(picture(c.image), null, RectF(x - half, y - half, x + half, y + half), paint)
            } else {
                fill.color = Color.argb(a, 255, 255, 255)
                canvas.drawCircle(x, y, r * k, fill)
            }
        }

        if (editing) {
            dash.color = if (c === selected) Color.YELLOW else Color.WHITE
            canvas.drawCircle(x, y, r + 6 * dp, dash)
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean =
        if (editing) handleEdit(e) else handlePlay(e)

    private fun handlePlay(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val i = e.actionIndex
                val id = e.getPointerId(i)
                val x = e.getX(i)
                val y = e.getY(i)
                if (gear.contains(x, y)) {
                    if (e.actionMasked == MotionEvent.ACTION_DOWN) editing = true
                    return true
                }
                val target = controls.firstOrNull { hit(it, x, y) } ?: return true
                if (target.kind == Kind.STICK) {
                    if (stickPointer == -1) {
                        stickPointer = id
                        updateStick(e, i)
                    }
                } else {
                    buttonPointers[id] = target
                    flush()
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (stickPointer != -1) {
                    val i = e.findPointerIndex(stickPointer)
                    if (i >= 0) updateStick(e, i)
                }
            }
            MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_UP ->
                release(e.getPointerId(e.actionIndex))
            MotionEvent.ACTION_CANCEL -> releaseAll()
        }
        return true
    }

    private fun handleEdit(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val i = e.actionIndex
                val x = e.getX(i)
                val y = e.getY(i)
                if (gear.contains(x, y)) {
                    editing = false
                    return true
                }
                val target = controls.lastOrNull { hit(it, x, y, slop = 1.3f) }
                if (target != null) {
                    selected = target
                    dragPointer = e.getPointerId(i)
                }
            }
            MotionEvent.ACTION_MOVE -> {
                val c = selected ?: return true
                val i = e.findPointerIndex(dragPointer)
                if (i >= 0) {
                    c.cx = (e.getX(i) / width).coerceIn(0.02f, 0.98f)
                    c.cy = (e.getY(i) / height).coerceIn(0.02f, 0.98f)
                    invalidate()
                }
            }
            MotionEvent.ACTION_POINTER_UP ->
                if (e.getPointerId(e.actionIndex) == dragPointer) dragPointer = -1
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> dragPointer = -1
        }
        return true
    }

    private fun updateStick(e: MotionEvent, i: Int) {
        val c = controls.first { it.kind == Kind.STICK }
        val r = stickRadius(c)
        var dx = (e.getX(i) - cxPx(c)) / r
        var dy = (e.getY(i) - cyPx(c)) / r
        val mag = hypot(dx, dy)
        if (mag > 1f) {
            dx /= mag
            dy /= mag
        }
        stickDx = dx
        stickDy = dy
        flush()
    }

    private fun release(id: Int) {
        buttonPointers.remove(id)
        if (id == stickPointer) {
            stickPointer = -1
            stickDx = 0f
            stickDy = 0f
        }
        flush()
    }

    private fun releaseAll() {
        buttonPointers.clear()
        stickPointer = -1
        stickDx = 0f
        stickDy = 0f
        dragPointer = -1
        flush()
    }

    /** Sends the state to the game when it changes, then redraws. */
    private fun flush() {
        var buttons = 0
        for (c in buttonPointers.values) buttons = buttons or c.mask
        val lx = (stickDx * 32767).toInt()
        val ly = (-stickDy * 32767).toInt()  // XInput: up is positive
        if (buttons != lastButtons || lx != lastLx || ly != lastLy) {
            lastButtons = buttons
            lastLx = lx
            lastLy = ly
            sink(buttons, lx, ly)
        }
        invalidate()
    }
}
