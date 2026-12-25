/*
 * This file is part of PortHub's build of PvZ-Portable.
 *
 * SPDX-License-Identifier: LGPL-3.0-or-later
 */

package io.github.wszqkzqk.pvzportable;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.Choreographer;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;

import org.libsdl.app.SDLActivity;

/**
 * Plays the game, which only knows a mouse, with a controller: the left stick moves a pointer and the D-pad or right
 * stick moves it slowly. A clicks, B right-clicks (puts back what the pointer carries), Start opens the menu, Y pauses.
 * The game gets ordinary mouse input, so none of its own code knows about controllers. A touch hides the pointer.
 */
final class PadPointer implements Choreographer.FrameCallback {
    private static final float DEAD_ZONE = 0.18f;
    /** Screen heights per second with the stick all the way over. */
    private static final float FAST = 1.15f;
    private static final float SLOW = 0.3f;

    private final Runnable menu;
    private final ViewGroup parent;
    private final PointerView view;

    private float x = -1, y = -1;
    private float leftX, leftY, rightX, rightY, hatX, hatY;
    private int keyX, keyY;
    private int buttons;
    private boolean moving;
    private long lastFrame;

    PadPointer(Context context, ViewGroup parent, Runnable menu) {
        this.menu = menu;
        this.parent = parent;
        view = new PointerView(context);
        view.setVisibility(View.GONE);
        parent.addView(view, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    boolean onMotion(MotionEvent e) {
        if ((e.getSource() & InputDevice.SOURCE_CLASS_JOYSTICK) == 0 || e.getActionMasked() != MotionEvent.ACTION_MOVE) return false;
        leftX = e.getAxisValue(MotionEvent.AXIS_X);
        leftY = e.getAxisValue(MotionEvent.AXIS_Y);
        rightX = e.getAxisValue(MotionEvent.AXIS_Z);
        rightY = e.getAxisValue(MotionEvent.AXIS_RZ);
        hatX = e.getAxisValue(MotionEvent.AXIS_HAT_X);
        hatY = e.getAxisValue(MotionEvent.AXIS_HAT_Y);
        start();
        return true;
    }

    boolean onKey(KeyEvent e) {
        InputDevice device = e.getDevice();
        boolean pad = device != null && (device.getSources() & InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD;
        if (!pad) return false;
        boolean down = e.getAction() == KeyEvent.ACTION_DOWN;
        boolean first = down && e.getRepeatCount() == 0;
        switch (e.getKeyCode()) {
            case KeyEvent.KEYCODE_BUTTON_A:
                if (first || !down) press(MotionEvent.BUTTON_PRIMARY, down);
                return true;
            case KeyEvent.KEYCODE_BUTTON_B:
                if (first || !down) press(MotionEvent.BUTTON_SECONDARY, down);
                return true;
            case KeyEvent.KEYCODE_BUTTON_START:
                if (first) menu.run();
                return true;
            case KeyEvent.KEYCODE_BUTTON_Y:
                if (first) SDLActivity.onNativeKeyDown(KeyEvent.KEYCODE_SPACE);
                else if (!down) SDLActivity.onNativeKeyUp(KeyEvent.KEYCODE_SPACE);
                return true;
            case KeyEvent.KEYCODE_DPAD_LEFT: keyX = down ? -1 : 0; start(); return true;
            case KeyEvent.KEYCODE_DPAD_RIGHT: keyX = down ? 1 : 0; start(); return true;
            case KeyEvent.KEYCODE_DPAD_UP: keyY = down ? -1 : 0; start(); return true;
            case KeyEvent.KEYCODE_DPAD_DOWN: keyY = down ? 1 : 0; start(); return true;
            default: return false;
        }
    }

    void hide() {
        if (view.getVisibility() == View.VISIBLE) {
            release();
            view.setVisibility(View.GONE);
        }
    }

    /** Lets go of everything: Android sends no "up" for what is held while the game goes to the background. */
    void release() {
        if (buttons != 0) {
            buttons = 0;
            SDLActivity.onNativeMouse(0, MotionEvent.ACTION_UP, x, y, false);
        }
        leftX = leftY = rightX = rightY = hatX = hatY = 0;
        keyX = keyY = 0;
    }

    private boolean show() {
        int w = parent.getWidth(), h = parent.getHeight();
        if (w <= 0 || h <= 0) return false;
        if (x < 0) {
            x = w / 2f;
            y = h / 2f;
        }
        if (view.getVisibility() != View.VISIBLE) {
            view.setVisibility(View.VISIBLE);
            view.bringToFront();
            SDLActivity.onNativeMouse(0, MotionEvent.ACTION_HOVER_MOVE, x, y, false);
        }
        view.at(x, y, h);
        return true;
    }

    private void press(int button, boolean down) {
        if (down) {
            if (!show()) return;
            buttons |= button;
            SDLActivity.onNativeMouse(buttons, MotionEvent.ACTION_DOWN, x, y, false);
        } else if ((buttons & button) != 0) {
            buttons &= ~button;
            SDLActivity.onNativeMouse(buttons, MotionEvent.ACTION_UP, x, y, false);
        }
    }

    private void start() {
        if (moving || (speedX() == 0 && speedY() == 0)) return;
        moving = true;
        lastFrame = 0;
        Choreographer.getInstance().postFrameCallback(this);
    }

    private static float curve(float along, float across) {
        float size = (float) Math.hypot(along, across);
        if (size < DEAD_ZONE) return 0;
        float amount = Math.min(1, (size - DEAD_ZONE) / (1 - DEAD_ZONE));
        return along / size * amount * amount;
    }

    private float speedX() {
        return curve(leftX, leftY) * FAST + (curve(rightX, rightY) + Math.max(-1, Math.min(1, hatX + keyX))) * SLOW;
    }

    private float speedY() {
        return curve(leftY, leftX) * FAST + (curve(rightY, rightX) + Math.max(-1, Math.min(1, hatY + keyY))) * SLOW;
    }

    @Override
    public void doFrame(long now) {
        float dx = speedX(), dy = speedY();
        if ((dx == 0 && dy == 0) || !show()) {
            moving = false;
            return;
        }
        float seconds = lastFrame == 0 ? 1 / 60f : Math.min(0.05f, (now - lastFrame) / 1e9f);
        lastFrame = now;
        int w = parent.getWidth(), h = parent.getHeight();
        // The game keeps its 4:3 picture in the middle
        float side = Math.max(0, (w - h * 4 / 3f) / 2);
        x = Math.max(side, Math.min(w - side - 1, x + dx * h * seconds));
        y = Math.max(0, Math.min(h - 1, y + dy * h * seconds));
        view.at(x, y, h);
        SDLActivity.onNativeMouse(buttons, buttons == 0 ? MotionEvent.ACTION_HOVER_MOVE : MotionEvent.ACTION_MOVE, x, y, false);
        Choreographer.getInstance().postFrameCallback(this);
    }

    /** The arrow. It takes no touches, so they reach the game under it. */
    private static final class PointerView extends View {
        private final Path arrow = new Path();
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint edge = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float px, py;
        private int size;

        PointerView(Context context) {
            super(context);
            fill.setColor(Color.WHITE);
            edge.setColor(Color.BLACK);
            edge.setStyle(Paint.Style.STROKE);
            edge.setStrokeJoin(Paint.Join.ROUND);
        }

        void at(float x, float y, int height) {
            if (size != height) {
                size = height;
                float u = height / 340f;
                edge.setStrokeWidth(u * 1.6f);
                arrow.reset();
                arrow.moveTo(0, 0);
                arrow.lineTo(0, 17 * u);
                arrow.lineTo(4 * u, 13.2f * u);
                arrow.lineTo(6.8f * u, 19.4f * u);
                arrow.lineTo(9.6f * u, 18.2f * u);
                arrow.lineTo(6.9f * u, 12.2f * u);
                arrow.lineTo(12.2f * u, 12.2f * u);
                arrow.close();
            }
            px = x;
            py = y;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            canvas.translate(px, py);
            canvas.drawPath(arrow, edge);
            canvas.drawPath(arrow, fill);
        }
    }
}
