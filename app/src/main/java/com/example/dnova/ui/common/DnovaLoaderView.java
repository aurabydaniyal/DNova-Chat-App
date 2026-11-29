package com.example.dnova.ui.common;

import android.animation.ObjectAnimator;
import android.animation.PropertyValuesHolder;
import android.animation.ValueAnimator;
import android.content.Context;
import android.util.AttributeSet;
import android.view.Gravity;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.view.animation.LinearInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.example.dnova.R;

/**
 * Branded DNOVA loader using the attached DNOVA orb logo with smooth pulse + orbit animation.
 * Used consistently across Splash, Registration, Search, Discovery, Handshake, and VPN connecting states.
 */
public class DnovaLoaderView extends FrameLayout {

    private final ImageView logoView;
    private ObjectAnimator spinAnimator;
    private ObjectAnimator pulseAnimator;

    public DnovaLoaderView(@NonNull Context context) {
        this(context, null);
    }

    public DnovaLoaderView(@NonNull Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public DnovaLoaderView(@NonNull Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        logoView = new ImageView(context);
        logoView.setImageResource(R.drawable.ic_dnova_logo);
        logoView.setScaleType(ImageView.ScaleType.FIT_CENTER);
        logoView.setContentDescription("Loading");
        LayoutParams lp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT);
        lp.gravity = Gravity.CENTER;
        addView(logoView, lp);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (getVisibility() == VISIBLE) {
            startAnimation();
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        stopAnimation();
        super.onDetachedFromWindow();
    }

    @Override
    public void setVisibility(int visibility) {
        super.setVisibility(visibility);
        if (visibility == VISIBLE) {
            startAnimation();
        } else {
            stopAnimation();
        }
    }

    public void startAnimation() {
        if (spinAnimator == null) {
            spinAnimator = ObjectAnimator.ofFloat(logoView, "rotation", 0f, 360f);
            spinAnimator.setDuration(2400L);
            spinAnimator.setRepeatCount(ValueAnimator.INFINITE);
            spinAnimator.setInterpolator(new LinearInterpolator());
        }
        if (pulseAnimator == null) {
            PropertyValuesHolder sx = PropertyValuesHolder.ofFloat("scaleX", 0.90f, 1.04f, 0.90f);
            PropertyValuesHolder sy = PropertyValuesHolder.ofFloat("scaleY", 0.90f, 1.04f, 0.90f);
            pulseAnimator = ObjectAnimator.ofPropertyValuesHolder(logoView, sx, sy);
            pulseAnimator.setDuration(1400L);
            pulseAnimator.setRepeatCount(ValueAnimator.INFINITE);
            pulseAnimator.setInterpolator(new AccelerateDecelerateInterpolator());
        }
        if (!spinAnimator.isRunning()) {
            spinAnimator.start();
        }
        if (!pulseAnimator.isRunning()) {
            pulseAnimator.start();
        }
    }

    public void stopAnimation() {
        if (spinAnimator != null) {
            spinAnimator.cancel();
        }
        if (pulseAnimator != null) {
            pulseAnimator.cancel();
        }
    }
}
