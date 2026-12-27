package io.github.colorosiconworkshop;

import android.content.ContentResolver;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import java.io.InputStream;

final class ImageUtil {
  private ImageUtil() { }

  /** Decode with a deterministic sample size so crop coordinates match across activities. */
  static Bitmap decode(ContentResolver resolver, Uri uri) throws Exception {
    BitmapFactory.Options bounds = new BitmapFactory.Options();
    bounds.inJustDecodeBounds = true;
    try (InputStream in = resolver.openInputStream(uri)) {
      BitmapFactory.decodeStream(in, null, bounds);
    }
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw new Exception("无法读取图片");
    int sample = 1;
    while (bounds.outWidth / sample > 1024 || bounds.outHeight / sample > 1024) sample *= 2;
    BitmapFactory.Options opts = new BitmapFactory.Options();
    opts.inSampleSize = sample;
    try (InputStream in = resolver.openInputStream(uri)) {
      Bitmap bitmap = BitmapFactory.decodeStream(in, null, opts);
      if (bitmap == null) throw new Exception("无法解码图片");
      return bitmap;
    }
  }
}
