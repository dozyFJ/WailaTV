package dev.dozyfj.wailatv;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.widget.FrameLayout;

/**
 * Pill Tab Bar из Pulse: дорожка-«пилюля», по которой плавно переезжает акцентная пилюля выбранной вкладки.
 */
final class SlidingTabs extends FrameLayout {
    private final Rect bounds = new Rect();
    private final GradientDrawable pill;
    private ValueAnimator slide;

    SlidingTabs(Context context, GradientDrawable pill) {
        super(context);
        this.pill = pill;
        setWillNotDraw(false);
    }

    void moveTo(final View tab, boolean animate) {
        if (tab.getWidth() == 0) {
            post(() -> moveTo(tab, false));
            return;
        }
        if (slide != null) {
            slide.cancel();
        }
        int[] target = position(tab);
        if (!animate || bounds.isEmpty()) {
            bounds.set(target[0], target[1], target[2], target[3]);
            invalidate();
            return;
        }
        final int fromLeft = bounds.left;
        final int fromRight = bounds.right;
        final int fromTop = bounds.top;
        final int fromBottom = bounds.bottom;
        slide = ValueAnimator.ofFloat(0.0f, 1.0f);
        slide.setDuration(180L);
        slide.addUpdateListener(animation -> {
            float progress = animation.getAnimatedFraction();
            bounds.set(fromLeft + Math.round((target[0] - fromLeft) * progress),
                    fromTop + Math.round((target[1] - fromTop) * progress),
                    fromRight + Math.round((target[2] - fromRight) * progress),
                    fromBottom + Math.round((target[3] - fromBottom) * progress));
            invalidate();
        });
        slide.start();
    }

    /** Координаты вкладки относительно этого контейнера (вкладки лежат во вложенной строке). */
    private int[] position(View tab) {
        int left = tab.getLeft();
        int top = tab.getTop();
        View parent = (View) tab.getParent();
        while (parent != null && parent != this) {
            left += parent.getLeft();
            top += parent.getTop();
            parent = parent.getParent() instanceof View ? (View) parent.getParent() : null;
        }
        return new int[]{left, top, left + tab.getWidth(), top + tab.getHeight()};
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        pill.setBounds(bounds);
        pill.draw(canvas);
    }
}
