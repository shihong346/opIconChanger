package io.github.colorosiconworkshop;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

public final class CropActivity extends Activity {
  static final String EXTRA_LEFT = "crop_left";
  static final String EXTRA_TOP = "crop_top";
  static final String EXTRA_SIDE = "crop_side";
  private CropView cropView;
  private SeekBar zoomBar;
  private boolean updatingBar;

  @Override protected void onCreate(Bundle b) {
    super.onCreate(b);
    Uri uri = getIntent().getData();
    if (uri == null) { setResult(RESULT_CANCELED); finish(); return; }
    Bitmap bitmap;
    try {
      bitmap = ImageUtil.decode(getContentResolver(), uri);
    } catch (Throwable t) {
      Toast.makeText(this, "无法打开图片：" + t.getMessage(), Toast.LENGTH_LONG).show();
      setResult(RESULT_CANCELED);
      finish();
      return;
    }
    LinearLayout root = new LinearLayout(this);
    root.setOrientation(LinearLayout.VERTICAL);
    root.setPadding(24, 16, 24, 16);
    TextView hint = new TextView(this);
    hint.setText("拖动图片调整位置，双指或下方滑块缩放。白色方框内为最终图标区域（输出方形图标）。");
    root.addView(hint);
    cropView = new CropView(this);
    root.addView(cropView, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
    cropView.setBitmap(bitmap);
    zoomBar = new SeekBar(this);
    zoomBar.setMax(300);
    zoomBar.setProgress(0);
    root.addView(zoomBar);
    zoomBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
      @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
        if (updatingBar || !fromUser) return;
        cropView.setZoom(1f + progress / 100f);
      }
      @Override public void onStartTrackingTouch(SeekBar seekBar) { }
      @Override public void onStopTrackingTouch(SeekBar seekBar) { }
    });
    cropView.setZoomListener(zoom -> {
      updatingBar = true;
      zoomBar.setProgress(Math.round((zoom - 1f) * 100f));
      updatingBar = false;
    });
    LinearLayout buttons = new LinearLayout(this);
    buttons.setOrientation(LinearLayout.HORIZONTAL);
    Button cancel = new Button(this);
    cancel.setText("取消");
    cancel.setOnClickListener(v -> { setResult(RESULT_CANCELED); finish(); });
    Button ok = new Button(this);
    ok.setText("使用这个裁剪");
    ok.setOnClickListener(v -> {
      int[] rect = cropView.cropRect();
      if (rect == null || rect[2] <= 0) { Toast.makeText(this, "裁剪失败", Toast.LENGTH_SHORT).show(); return; }
      Intent out = new Intent();
      out.putExtra(EXTRA_LEFT, rect[0]);
      out.putExtra(EXTRA_TOP, rect[1]);
      out.putExtra(EXTRA_SIDE, rect[2]);
      setResult(RESULT_OK, out);
      finish();
    });
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
    buttons.addView(cancel, lp);
    buttons.addView(ok, lp);
    root.addView(buttons);
    setContentView(root);
  }
}
