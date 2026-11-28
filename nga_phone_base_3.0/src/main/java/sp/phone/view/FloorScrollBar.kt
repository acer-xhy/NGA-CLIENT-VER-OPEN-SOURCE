package sp.phone.view

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.os.Build
import android.util.TypedValue
import android.view.MotionEvent
import android.view.RoundedCorner
import android.view.WindowInsets
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.core.view.ViewCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.appbar.AppBarLayout
import sp.phone.theme.ThemeManager

/**
 * 帖子页右侧的楼层滚动条。
 *
 * 滑动时出现一根细滚动条，停下 1 秒后淡出并往右滑走；
 * 显示期间按住滑块（或气泡）拖动，可在本页内快速跳到对应楼层，气泡同步显示「当前楼/总楼数」。
 * 隐藏时不拦截任何触摸，楼层右侧的菜单按钮照常可点。
 */
class FloorScrollBar private constructor(
    context: Context,
    private val recyclerView: RecyclerView,
    private val source: Source
) : View(context) {

    interface Source {
        /** 列表第 position 项的楼层号（主楼为 0），未知时返回 -1 */
        fun floorAt(position: Int): Int

        /** 全帖最后一楼的楼层号，未知时返回 -1 */
        fun lastFloor(): Int

        /** 开始按住滑块拖动 */
        fun onDragStart()

        /** 松开滑块并完成定位 */
        fun onDragEnd()
    }

    companion object {
        /** 停止滑动后多久开始淡出：停 1 秒，手指来得及按住滑块拖动 */
        private const val HIDE_DELAY = 1000L

        @JvmStatic
        fun attach(parent: ViewGroup, recyclerView: RecyclerView, source: Source): FloorScrollBar {
            val bar = FloorScrollBar(parent.context, recyclerView, source)
            parent.addView(
                bar,
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            return bar
        }
    }

    private fun dp(v: Float) = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics
    )

    private fun sp(v: Float) = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics
    )

    private val touchWidth = dp(48f)
    private val thumbHeight = dp(40f)
    private val trackWidth = dp(5f)
    private val edgeMargin = dp(2f)
    private val verticalMargin = dp(8f)

    private val accent = runCatching {
        ThemeManager.getInstance().getAccentColor(context)
    }.getOrDefault(Color.rgb(0, 130, 200))

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(40, 128, 128, 128) }
    private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent }
    private val bubblePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(220, 48, 48, 48) }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = sp(12f)
        isFakeBoldText = true
    }
    private val subTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(180, 255, 255, 255)
        textSize = sp(12f)
    }

    private val rect = RectF()

    /** 上一次画气泡的位置，按住气泡也能拖动 */
    private val bubbleRect = RectF()

    /** 按下时手指相对滑块中心的偏移，拖动时保持不变，按下那一下滑块不会跳 */
    private var grabOffset = 0f

    private var shown = false
    private var dragging = false

    /** 拖动时滑块中心的 y（相对本 View） */
    private var dragY = 0f

    private val hideRunnable = Runnable { if (!dragging) fadeOut() }

    private val preDrawListener = ViewTreeObserver.OnPreDrawListener {
        if (dragging) invalidate()
        true
    }

    init {
        alpha = 0f
        translationX = dp(16f)
        isClickable = false
        recyclerView.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) {
                if (dy != 0) {
                    show()
                }
                invalidate()
            }

            override fun onScrollStateChanged(rv: RecyclerView, newState: Int) {
                if (newState == RecyclerView.SCROLL_STATE_IDLE) {
                    scheduleHide()
                } else {
                    removeCallbacks(hideRunnable)
                }
            }
        })
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        viewTreeObserver.addOnPreDrawListener(preDrawListener)
    }

    override fun onDetachedFromWindow() {
        viewTreeObserver.removeOnPreDrawListener(preDrawListener)
        removeCallbacks(hideRunnable)
        super.onDetachedFromWindow()
    }

    private fun canShow(): Boolean {
        val count = recyclerView.adapter?.itemCount ?: 0
        // 一屏放得下的页不需要滚动条
        return count > 1 && (recyclerView.canScrollVertically(1) || recyclerView.canScrollVertically(-1))
    }

    private fun show() {
        if (!canShow()) return
        removeCallbacks(hideRunnable)
        if (!shown) {
            shown = true
            animate().cancel()
            animate().alpha(1f).translationX(0f).setDuration(120).start()
        }
    }

    private fun scheduleHide() {
        removeCallbacks(hideRunnable)
        postDelayed(hideRunnable, HIDE_DELAY)
    }

    private fun fadeOut() {
        if (!shown) return
        shown = false
        clearGestureExclusion()
        animate().cancel()
        // 淡出的同时往右滑出
        animate().alpha(0f).translationX(dp(16f)).setDuration(220).start()
    }

    // 列表上下的内边距（标题栏、页码栏盖住的部分）不放滚动条；
    // 下面还要躲开屏幕底部的圆角和导航条（手势条）
    private val trackTop get() = verticalMargin + recyclerView.paddingTop
    private val windowLocation = IntArray(2)

    private val trackBottom: Float
        get() {
            val insets = rootWindowInsets
            val systemBottom = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                insets?.getInsets(
                    WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
                )?.bottom ?: 0
            } else {
                0
            }
            getLocationInWindow(windowLocation)
            val cornerBottom = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val corner = insets?.getRoundedCorner(RoundedCorner.POSITION_BOTTOM_RIGHT)
                corner?.center?.y?.minus(windowLocation[1])?.toFloat() ?: height.toFloat()
            } else {
                height.toFloat()
            }
            getLocationInWindow(windowLocation)
            rootView.getLocationInWindow(windowLocation)
            val safeWindowBottom = windowLocation[1] + rootView.height - systemBottom
            getLocationInWindow(windowLocation)
            val safeBottom = minOf(
                height - recyclerView.paddingBottom.toFloat(),
                cornerBottom,
                (safeWindowBottom - windowLocation[1]).toFloat()
            )
            return safeBottom - verticalMargin
        }

    private val safeRight: Float
        get() {
            val insets = rootWindowInsets
            val systemRight = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                insets?.getInsets(
                    WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
                )?.right ?: 0
            } else {
                0
            }
            getLocationInWindow(windowLocation)
            val myRight = windowLocation[0] + width
            rootView.getLocationInWindow(windowLocation)
            val safeWindowRight = windowLocation[0] + rootView.width - systemRight
            return (myRight - safeWindowRight).coerceAtLeast(0).toFloat()
        }

    private val thumbRadius get() = minOf(thumbHeight / 2, (trackBottom - trackTop).coerceAtLeast(0f) / 2)

    /**
     * 当前滚动位置对应的 0..1，按楼数算而不是按像素：
     * 上方已滑过的楼数 ÷（上方已滑过的 + 下方还没看到的）。
     * 屏幕外的楼不管多高都算 1，所以图片加载、楼层高度变化时滑块不会跳。
     */
    private fun scrollFraction(): Float {
        val lm = recyclerView.layoutManager as? LinearLayoutManager ?: return 0f
        val count = recyclerView.adapter?.itemCount ?: 0
        val first = lm.findFirstVisibleItemPosition()
        val last = lm.findLastVisibleItemPosition()
        if (count <= 1 || first < 0 || last < first) return 0f
        val top = recyclerView.paddingTop
        val bottom = recyclerView.height - recyclerView.paddingBottom
        val firstView = lm.findViewByPosition(first)
        val lastView = lm.findViewByPosition(last)
        val hiddenTop = firstView?.takeIf { it.height > 0 }
            ?.let { ((top - it.top).toFloat() / it.height).coerceIn(0f, 1f) } ?: 0f
        val hiddenBottom = lastView?.takeIf { it.height > 0 }
            ?.let { ((it.bottom - bottom).toFloat() / it.height).coerceIn(0f, 1f) } ?: 0f
        val above = first + hiddenTop
        val below = (count - 1 - last) + hiddenBottom
        if (above + below <= 0f) return 0f
        return (above / (above + below)).coerceIn(0f, 1f)
    }

    private fun thumbCenterY(): Float {
        if (dragging) return dragY
        val radius = thumbRadius
        val travel = (trackBottom - trackTop - radius * 2).coerceAtLeast(0f)
        return trackTop + radius + travel * scrollFraction()
    }

    private fun fractionForY(y: Float): Float {
        val radius = thumbRadius
        val travel = trackBottom - trackTop - radius * 2
        if (travel <= 0) return 0f
        return ((y - trackTop - radius) / travel).coerceIn(0f, 1f)
    }

    private fun positionForFraction(fraction: Float): Int {
        val count = recyclerView.adapter?.itemCount ?: 0
        if (count <= 0) return -1
        return Math.round(fraction * (count - 1)).coerceIn(0, count - 1)
    }

    private fun scrollToFraction(fraction: Float) {
        val lm = recyclerView.layoutManager as? LinearLayoutManager ?: return
        val position = positionForFraction(fraction)
        if (position < 0) return
        recyclerView.stopScroll()
        if (fraction >= 1f) {
            // 拖到底：最后一楼可能比一屏还高，滚到列表真正的底部
            lm.scrollToPositionWithOffset(position, 0)
            recyclerView.post { recyclerView.scrollBy(0, recyclerView.computeVerticalScrollRange()) }
        } else {
            lm.scrollToPositionWithOffset(position, 0)
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (alpha <= 0f || trackBottom <= trackTop) return
        val right = width - safeRight - edgeMargin

        // 轨道
        rect.set(right - trackWidth, trackTop, right, trackBottom)
        canvas.drawRoundRect(rect, trackWidth / 2, trackWidth / 2, trackPaint)

        // 滑块
        val centerY = thumbCenterY()
        val radius = thumbRadius
        rect.set(right - trackWidth, centerY - radius, right, centerY + radius)
        canvas.drawRoundRect(rect, trackWidth / 2, trackWidth / 2, thumbPaint)

        // 气泡：只在按住滑块拖动时显示（平时滑动浏览只有一根滚动条）
        val position = if (dragging) positionForFraction(fractionForY(dragY)) else -1
        val floor = if (position >= 0) source.floorAt(position) else -1
        if (floor < 0) {
            bubbleRect.setEmpty()
            if (shown) updateGestureExclusion(centerY)
            return
        }
        // 一行紧凑显示：「12/33」，主楼显示「主楼/33」
        val last = source.lastFloor()
        val current = if (floor == 0) "主楼" else floor.toString()
        val total = if (last > 0) "/$last" else ""

        val padH = dp(7f)
        val padV = dp(3f)
        val currentW = textPaint.measureText(current)
        val totalW = subTextPaint.measureText(total)
        val textH = textPaint.fontMetrics.let { it.descent - it.ascent }
        val bw = currentW + totalW + padH * 2
        val bh = textH + padV * 2
        val bRight = right - trackWidth - dp(6f)
        val bTop = (centerY - bh / 2).coerceIn(0f, (height - bh).coerceAtLeast(0f))
        rect.set(bRight - bw, bTop, bRight, bTop + bh)
        bubbleRect.set(rect)
        canvas.drawRoundRect(rect, bh / 2, bh / 2, bubblePaint)
        updateGestureExclusion(centerY)
        val baseline = bTop + padV - textPaint.fontMetrics.ascent
        canvas.drawText(current, rect.left + padH, baseline, textPaint)
        canvas.drawText(total, rect.left + padH + currentW, baseline, subTextPaint)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                // 只有显示出来时、按在滑块或气泡上才接管，其余触摸照常交给帖子列表
                if (!shown || alpha < 0.5f) {
                    return false
                }
                val centerY = thumbCenterY()
                val onThumb = event.x >= width - safeRight - touchWidth && Math.abs(event.y - centerY) <= thumbHeight
                val slop = dp(8f)
                val onBubble = event.x >= bubbleRect.left - slop && event.x <= bubbleRect.right + slop &&
                        event.y >= bubbleRect.top - slop && event.y <= bubbleRect.bottom + slop
                if (!onThumb && !onBubble) {
                    return false
                }
                // 按住时停止惯性滑动，并保持显示
                recyclerView.stopScroll()
                shown = true
                animate().cancel()
                alpha = 1f
                translationX = 0f
                dragging = true
                source.onDragStart()
                grabOffset = event.y - centerY
                dragY = centerY
                parent?.requestDisallowInterceptTouchEvent(true)
                removeCallbacks(hideRunnable)
                invalidate()
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (dragging) {
                    dragTo(event.y - grabOffset)
                    return true
                }
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (dragging) {
                    dragging = false
                    parent?.requestDisallowInterceptTouchEvent(false)
                    invalidate()
                    scheduleHide()
                    // 拖动是直接跳位置，不会带动标题栏；松手后按是否回到顶部同步一下并记录阅读进度
                    recyclerView.post {
                        syncAppBar()
                        source.onDragEnd()
                    }
                    return true
                }
            }
        }
        return dragging
    }

    private val exclusionRect = Rect()
    private var exclusionActive = false

    /**
     * 全面屏手势下屏幕右边缘是系统「返回」手势区，按在滑块上会被系统当成返回。
     * 显示时把滑块和气泡那一小块从返回手势里排除，隐藏后还给系统。
     */
    private fun updateGestureExclusion(centerY: Float) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val touchLeft = width - safeRight - touchWidth
        val left = (if (bubbleRect.isEmpty) touchLeft else minOf(bubbleRect.left, touchLeft)).toInt().coerceAtLeast(0)
        val half = (thumbHeight / 2 + dp(8f)).toInt()
        exclusionRect.set(
            left,
            (centerY - half).toInt().coerceAtLeast(0),
            width,
            (centerY + half).toInt().coerceAtMost(height)
        )
        ViewCompat.setSystemGestureExclusionRects(this, listOf(exclusionRect))
        exclusionActive = true
    }

    private fun clearGestureExclusion() {
        if (exclusionActive) {
            exclusionActive = false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ViewCompat.setSystemGestureExclusionRects(this, emptyList())
            }
        }
    }

    /** 回到顶部时展开标题栏，否则收起，和手指滑动的效果一致 */
    private fun syncAppBar() {
        var p = recyclerView.parent
        while (p is View) {
            if (p is CoordinatorLayout) {
                for (i in 0 until p.childCount) {
                    val child = p.getChildAt(i)
                    if (child is AppBarLayout) {
                        child.setExpanded(!recyclerView.canScrollVertically(-1), true)
                        return
                    }
                }
            }
            p = p.parent
        }
    }

    private fun dragTo(y: Float) {
        dragY = y.coerceIn(trackTop + thumbRadius, trackBottom - thumbRadius)
        scrollToFraction(fractionForY(dragY))
        invalidate()
    }
}
