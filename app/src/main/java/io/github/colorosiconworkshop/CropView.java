package io.github.colorosiconworkshop;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;

/** Square crop editor: drag to move, pinch or use the zoom callback to scale. */
final class CropView extends View {
  interface ZoomListener { void onZoomChanged(float zoom); }

  private final Paint bitmapPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
  private final Paint dimPaint = new Paint();
  private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Path dimPath = new Path();
  private final RectF frame = new RectF();
  private final ScaleGestureDetector scaleDetector;
  private Bitmap bitmap;
  private float zoom = 1f;
  private float panX, panY;
  private float baseScale = 1f;
  private float lastX, lastY;
  private boolean dragging;
  private ZoomListener zoomListener;

  CropView(Context context) { this(context, null); }

  CropView(Context context, AttributeSet attrs) {
    super(context, attrs);
    dimPaint.setColor(0x99000000);
    borderPaint.setColor(0xFFFFFFFF);
    borderPaint.setStyle(Paint.Style.STROKE);
    borderPaint.setStrokeWidth(context.getResources().getDisplayMetrics().density * 2f);
    scaleDetector = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
      @Override public boolean onScale(ScaleGestureDetector detector) {
        setZoomInternal(zoom * detector.getScaleFactor(), true);
        return true;
      }
    });
  }

  void setBitmap(Bitmap bmp) {
    bitmap = bmp;
    zoom = 1f;
    panX = panY = 0f;
    requestLayout();
    invalidate();
  }

  void setZoomListener(ZoomListener listener) { zoomListener = listener; }

  void setZoom(float newZoom) {
    setZoomInternal(newZoom, false);
  }

  private void setZoomInternal(float newZoom, boolean notify) {
    if (bitmap == null) return;
    zoom = Math.max(1f, Math.min(4f, newZoom));
    clampPan();
    if (notify && zoomListener != null) zoomListener.onZoomChanged(zoom);
    invalidate();
  }

  @Override protected void onSizeChanged(int w, int h, int oldw, int oldh) {
    super.onSizeChanged(w, h, oldw, oldh);
    float side = Math.min(w, h) * 0.82f;
    float left = (w - side) / 2f;
    float top = (h - side) / 2f;
    frame.set(left, top, left + side, top + side);
    if (bitmap != null) {
      baseScale = side / Math.min(bitmap.getWidth(), bitmap.getHeight());
      clampPan();
    }
  }

  private float displayScale() { return baseScale * zoom; }

  private void clampPan() {
    if (bitmap == null || getWidth() == 0 || getHeight() == 0) return;
    if (baseScale <= 0f) baseScale = frame.width() / Math.min(bitmap.getWidth(), bitmap.getHeight());
    float scale = displayScale();
    float dispW = bitmap.getWidth() * scale;
    float dispH = bitmap.getHeight() * scale;
    float centerLeft = (getWidth() - dispW) / 2f;
    float centerTop = (getHeight() - dispH) / 2f;
    float left = centerLeft + panX;
    float top = centerTop + panY;
    float minLeft = frame.right - dispW;
    float maxLeft = frame.left;
    float minTop = frame.bottom - dispH;
    float maxTop = frame.top;
    if (left < minLeft) left = minLeft;
    if (left > maxLeft) left = maxLeft;
    if (top < minTop) top = minTop;
    if (top > maxTop) top = maxTop;
    panX = left - centerLeft;
    panY = top - centerTop;
  }

  @Override protected void onDraw(Canvas canvas) {
    super.onDraw(canvas);
    if (bitmap == null || frame.width() <= 0) return;
    float scale = displayScale();
    float dispW = bitmap.getWidth() * scale;
    float dispH = bitmap.getHeight() * scale;
    float left = (getWidth() - dispW) / 2f + panX;
    float top = (getHeight() - dispH) / 2f + panY;
    Matrix matrix = new Matrix();
    matrix.postScale(scale, scale);
    matrix.postTranslate(left, top);
    canvas.drawBitmap(bitmap, matrix, bitmapPaint);

    float w = getWidth(), h = getHeight();
    float radius = frame.width() * 0.25f;
    dimPath.reset();
    dimPath.setFillType(Path.FillType.EVEN_ODD);
    dimPath.addRect(0, 0, w, h, Path.Direction.CW);
    dimPath.addRoundRect(frame, radius, radius, Path.Direction.CW);
    canvas.drawPath(dimPath, dimPaint);
    canvas.drawRoundRect(frame, radius, radius, borderPaint);
  }

  int[] cropRect() {
    if (bitmap == null || frame.width() <= 0) return null;
    float scale = displayScale();
    float dispW = bitmap.getWidth() * scale;
    float dispH = bitmap.getHeight() * scale;
    float left = (getWidth() - dispW) / 2f + panX;
    float top = (getHeight() - dispH) / 2f + panY;
    float side = frame.width() / scale;
    int x = Math.round((frame.left - left) / scale);
    int y = Math.round((frame.top - top) / scale);
    int s = Math.round(side);
    s = Math.max(1, Math.min(s, Math.min(bitmap.getWidth(), bitmap.getHeight())));
    x = Math.max(0, Math.min(x, bitmap.getWidth() - s));
    y = Math.max(0, Math.min(y, bitmap.getHeight() - s));
    return new int[]{x, y, s};
  }

  @Override public boolean onTouchEvent(MotionEvent event) {
    if (bitmap == null) return true;
    scaleDetector.onTouchEvent(event);
    switch (event.getActionMasked()) {
      case MotionEvent.ACTION_DOWN:
        lastX = event.getX();
        lastY = event.getY();
        dragging = true;
        break;
      case MotionEvent.ACTION_MOVE:
        if (dragging && event.getPointerCount() == 1 && !scaleDetector.isInProgress()) {
          float x = event.getX(), y = event.getY();
          panX += x - lastX;
          panY += y - lastY;
          lastX = x;
          lastY = y;
          clampPan();
          invalidate();
        }
        break;
      case MotionEvent.ACTION_UP:
      case MotionEvent.ACTION_CANCEL:
        dragging = false;
        break;
    }
    return true;
  }
}
