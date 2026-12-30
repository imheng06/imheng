package com.imheng.screencoach;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.io.InputStream;

/**
 * Stands in for the Claude app: another app, in its own process, that receives a shared picture and text, or the message
 * for a call, and shows it. In Java, because the test app has no Kotlin library of its own.
 */
public class FakeClaudeActivity extends Activity {
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setPadding(24, 120, 24, 24);
        TextView words = new TextView(this);
        column.addView(words);
        if (Intent.ACTION_VIEW.equals(getIntent().getAction())) {
            Uri link = getIntent().getData();
            words.setText("Fake Claude was called with: " + link.getQueryParameter("q")
                    + "\nModel: " + link.getQueryParameter("model"));
            setContentView(column);
            return;
        }
        try {
            Uri uri = getIntent().getParcelableExtra(Intent.EXTRA_STREAM);
            Bitmap picture;
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                picture = BitmapFactory.decodeStream(in);
            }
            words.setText("Fake Claude got " + picture.getWidth() + "x" + picture.getHeight()
                    + (showsEye(picture) ? " with the eye in it" : "") + " and: "
                    + getIntent().getStringExtra(Intent.EXTRA_TEXT));
            ImageView image = new ImageView(this);
            image.setImageBitmap(picture);
            column.addView(image);
        } catch (Exception e) {
            words.setText("Fake Claude failed: " + e);
        }
        setContentView(column);
    }

    /** Looks for a patch in the green of the floating eye, which must not cover the user's game in the picture. */
    private static boolean showsEye(Bitmap picture) {
        int spots = 0;
        for (int y = 0; y < picture.getHeight(); y += 4) {
            for (int x = 0; x < picture.getWidth(); x += 4) {
                int p = picture.getPixel(x, y);
                if (Math.abs(Color.red(p) - 0x1E) < 12 && Math.abs(Color.green(p) - 0x7F) < 12
                        && Math.abs(Color.blue(p) - 0x68) < 12) spots++;
            }
        }
        return spots > 40;
    }
}
