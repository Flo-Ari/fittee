package com.fittee.app;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.media.ExifInterface;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;

final class PlatformCamera {
    static File prepare(File input) throws IOException {
        File output = new File(input.getParentFile(), input.getName().replace(".jpg", "-preview.jpg"));
        try {
            Bitmap image = photo(input);
            try (var stream = Files.newOutputStream(output.toPath())) {
                if (!image.compress(Bitmap.CompressFormat.JPEG, 85, stream)) throw new IOException();
            } finally {
                image.recycle();
            }
            return output;
        } finally {
            Files.deleteIfExists(input.toPath());
        }
    }

    @android.annotation.SuppressLint("ExifInterface") // Only system camera JPEG orientation is read on API 30+.
    static Bitmap photo(File file) throws IOException {
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getPath(), options);
        if (options.outWidth <= 0 || options.outHeight <= 0) throw new IOException("无法读取照片");
        options.inSampleSize = 1;
        while (Math.max(options.outWidth, options.outHeight) / options.inSampleSize > 1600) {
            options.inSampleSize *= 2;
        }
        options.inJustDecodeBounds = false;
        Bitmap image = BitmapFactory.decodeFile(file.getPath(), options);
        if (image == null) throw new IOException("无法读取照片");
        ExifInterface exif = new ExifInterface(file.getPath());
        int orientation = exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
        Matrix transform = new Matrix();
        switch (orientation) {
            case ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> transform.setScale(-1, 1);
            case ExifInterface.ORIENTATION_ROTATE_180 -> transform.setRotate(180);
            case ExifInterface.ORIENTATION_FLIP_VERTICAL -> transform.setScale(1, -1);
            case ExifInterface.ORIENTATION_TRANSPOSE -> {
                transform.setScale(-1, 1);
                transform.postRotate(270);
            }
            case ExifInterface.ORIENTATION_ROTATE_90 -> transform.setRotate(90);
            case ExifInterface.ORIENTATION_TRANSVERSE -> {
                transform.setScale(-1, 1);
                transform.postRotate(90);
            }
            case ExifInterface.ORIENTATION_ROTATE_270 -> transform.setRotate(270);
            default -> { return image; }
        }
        Bitmap rotated = Bitmap.createBitmap(image, 0, 0, image.getWidth(), image.getHeight(), transform, true);
        if (rotated != image) image.recycle();
        return rotated;
    }

}
