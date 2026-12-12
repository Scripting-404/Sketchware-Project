package pro.sketchware.ux;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Outline;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import pro.sketchware.mcp.McpUi;

/** Profile: name, username (limited edits) and photo, stored on this device. */
public final class ProfileActivity extends AppCompatActivity {
    private ImageView photo;
    private EditText nameInput, usernameInput;
    private TextView limitView;
    private final ActivityResultLauncher<String> picker = registerForActivityResult(new ActivityResultContracts.GetContent(), this::savePhoto);

    @Override protected void onCreate(@Nullable Bundle state) {
        super.onCreate(state);
        LinearLayout content = McpUi.screen(this, "Profile");
        int size = McpUi.dp(this, 112);
        photo = new ImageView(this);
        photo.setScaleType(ImageView.ScaleType.CENTER_CROP);
        photo.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline outline) { outline.setOval(0, 0, v.getWidth(), v.getHeight()); }
        });
        photo.setClipToOutline(true);
        photo.setBackgroundColor(0x33888888);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(size, size);
        lp.topMargin = McpUi.dp(this, 12);
        lp.gravity = android.view.Gravity.CENTER_HORIZONTAL;
        content.addView(photo, lp);
        Button change = McpUi.button(this, content, "CHANGE PHOTO");
        change.setOnClickListener(v -> picker.launch("image/*"));

        McpUi.label(this, content, "NAME");
        nameInput = McpUi.edit(this, content, "Your name");
        nameInput.setText(ProfileStore.name(this));
        McpUi.label(this, content, "USERNAME");
        usernameInput = McpUi.edit(this, content, "username");
        usernameInput.setText(ProfileStore.username(this));
        limitView = McpUi.text(this, content, "", 12);
        Button save = McpUi.button(this, content, "SAVE");
        save.setOnClickListener(v -> save());
        McpUi.text(this, content, "The profile is stored only on this phone. Sign-in with Google is not part of this version.", 12);
        refresh();
    }

    private void refresh() {
        File f = ProfileStore.photoFile(this);
        if (f.isFile()) photo.setImageBitmap(BitmapFactory.decodeFile(f.getAbsolutePath()));
        boolean first = ProfileStore.username(this).isEmpty();
        limitView.setText(first
                ? "Your first username is free. After that you can change it " + ProfileStore.MAX_CHANGES + " times every " + ProfileStore.WINDOW_DAYS + " days."
                : "Username changes left: " + ProfileStore.changesLeft(this) + " of " + ProfileStore.MAX_CHANGES + " (per " + ProfileStore.WINDOW_DAYS + " days).");
    }

    private void save() {
        ProfileStore.setName(this, nameInput.getText().toString());
        String error = ProfileStore.setUsername(this, usernameInput.getText().toString());
        if (error != null) {
            Toast.makeText(this, error, Toast.LENGTH_LONG).show();
            usernameInput.setText(ProfileStore.username(this));
        } else {
            Toast.makeText(this, "Saved", Toast.LENGTH_SHORT).show();
        }
        refresh();
    }

    private void savePhoto(@Nullable Uri uri) {
        if (uri == null) return;
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            Bitmap src = BitmapFactory.decodeStream(in);
            if (src == null) throw new IllegalStateException("not an image");
            int side = Math.min(src.getWidth(), src.getHeight());
            Bitmap square = Bitmap.createBitmap(src, (src.getWidth() - side) / 2, (src.getHeight() - side) / 2, side, side);
            Bitmap out = Bitmap.createScaledBitmap(square, Math.min(side, 512), Math.min(side, 512), true);
            try (FileOutputStream fos = new FileOutputStream(ProfileStore.photoFile(this))) {
                out.compress(Bitmap.CompressFormat.PNG, 100, fos);
            }
            refresh();
        } catch (Exception e) {
            Toast.makeText(this, "Could not use that image.", Toast.LENGTH_SHORT).show();
        }
    }
}
