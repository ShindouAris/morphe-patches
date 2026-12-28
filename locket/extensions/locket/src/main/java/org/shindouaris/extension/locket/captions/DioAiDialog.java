package org.shindouaris.extension.locket.captions;

import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.util.Base64;
import android.view.View;
import android.widget.*;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import org.shindouaris.extension.locket.camera.LocketCaptureBridge;
import static org.shindouaris.extension.locket.LocketStrings.t;

final class DioAiDialog {
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    static void open(Dialog owner, Consumer<LocketCaptionPresets.CustomCard> apply) {
        Context ctx = owner.getContext();
        File file = LocketCaptureBridge.reviewStill();
        if (file == null) {
            Toast.makeText(ctx, t("locket.dio_photo"), Toast.LENGTH_LONG).show();
            return;
        }
        IO.execute(() -> {
            try {
                BitmapFactory.Options opts = new BitmapFactory.Options();
                opts.inJustDecodeBounds = true;
                BitmapFactory.decodeFile(file.getPath(), opts);
                opts.inSampleSize = 1;
                while (Math.max(opts.outWidth, opts.outHeight) / opts.inSampleSize > 1536)
                    opts.inSampleSize = Math.max(opts.inSampleSize, 1) * 2;
                opts.inJustDecodeBounds = false;
                Bitmap input = BitmapFactory.decodeFile(file.getPath(), opts);
                if (input == null) throw new IllegalArgumentException();
                float scale = Math.min(1f, 1024f / Math.max(input.getWidth(), input.getHeight()));
                Bitmap preview = Bitmap.createScaledBitmap(input,
                        Math.max(1, Math.round(input.getWidth() * scale)),
                        Math.max(1, Math.round(input.getHeight() * scale)), true);
                MAIN.post(() -> {
                    if (owner.isShowing() && file.equals(LocketCaptureBridge.reviewStill()))
                        show(owner, file, preview, apply);
                });
            } catch (RuntimeException e) {
                MAIN.post(() -> {
                    if (owner.isShowing()) Toast.makeText(ctx, t("locket.dio_photo"), Toast.LENGTH_LONG).show();
                });
            }
        });
    }

    private static Spinner picker(Context ctx, String... items) {
        Spinner spinner = new Spinner(ctx);
        spinner.setAdapter(new ArrayAdapter<>(ctx, android.R.layout.simple_spinner_dropdown_item, items));
        return spinner;
    }

    private static void show(Dialog owner, File file, Bitmap preview,
                             Consumer<LocketCaptionPresets.CustomCard> apply) {
        Context ctx = owner.getContext();
        LinearLayout body = new LinearLayout(ctx);
        body.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(16 * ctx.getResources().getDisplayMetrics().density);
        body.setPadding(pad, pad, pad, 0);
        ImageView image = new ImageView(ctx);
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        image.setImageBitmap(preview);
        body.addView(image, -1, pad * 8);
        Spinner provider = picker(ctx, "Google Gemini", "Dio · HTTPS");
        body.addView(provider, -1, pad * 3);
        EditText endpoint = new EditText(ctx);
        endpoint.setHint("https://…/generateCaption");
        endpoint.setSingleLine();
        endpoint.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        endpoint.setVisibility(View.GONE);
        body.addView(endpoint);
        EditText key = new EditText(ctx);
        key.setSingleLine();
        key.setHint("Gemini API key");
        key.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        key.setSaveEnabled(false);
        key.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        body.addView(key);
        provider.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> a, View v, int index, long id) {
                endpoint.setVisibility(index == 0 ? View.GONE : View.VISIBLE);
                key.setText("");
                key.setHint(index == 0 ? "Gemini API key" : t("locket.dio_bearer"));
            }
            @Override public void onNothingSelected(AdapterView<?> a) {}
        });
        TextView status = new TextView(ctx);
        status.setText(t("locket.dio_notice"));
        body.addView(status);
        ScrollView scroll = new ScrollView(ctx);
        scroll.addView(body);
        AlertDialog dialog = new AlertDialog.Builder(ctx).setTitle(t("locket.dio_ai")).setView(scroll)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(t("locket.dio_send"), null).show();
        dialog.setOnDismissListener(d -> key.setText(""));
        Button send = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        send.setOnClickListener(v -> {
            boolean gemini = provider.getSelectedItemPosition() == 0;
            String secret = key.getText().toString().trim();
            String url = endpoint.getText().toString().trim();
            if (gemini && secret.isEmpty()) { key.setError("Gemini API key"); return; }
            if (!gemini && !url.startsWith("https://")) { endpoint.setError("HTTPS"); return; }
            if (!owner.isShowing() || !file.equals(LocketCaptureBridge.reviewStill())) {
                dialog.dismiss();
                return;
            }
            status.setText(t("locket.dio_wait"));
            for (View item : new View[]{send, provider, key, endpoint}) item.setEnabled(false);
            String language = t("locket.dio_language");
            IO.execute(() -> {
                try {
                    ByteArrayOutputStream data = new ByteArrayOutputStream();
                    if (!preview.compress(Bitmap.CompressFormat.JPEG, 85, data)) throw new IllegalStateException();
                    String jpeg = Base64.encodeToString(data.toByteArray(), Base64.NO_WRAP);
                    List<String> lines = DioAi.request(gemini, url, secret, jpeg, language);
                    MAIN.post(() -> {
                        if (!dialog.isShowing() || !owner.isShowing()) return;
                        dialog.dismiss();
                        if (!file.equals(LocketCaptureBridge.reviewStill())) return;
                        new AlertDialog.Builder(ctx).setTitle(t("locket.dio_choose"))
                                .setItems(lines.toArray(new String[0]), (d, i) -> {
                                    if (!owner.isShowing() || !file.equals(LocketCaptureBridge.reviewStill())) return;
                                    LocketCaptionPresets.CustomCard style = DioCaption.templates()[1];
                                    apply.accept(new LocketCaptionPresets.CustomCard(style.emoji, lines.get(i),
                                            style.fromHex, style.midHex, style.toHex, style.textColorHex));
                                }).show();
                    });
                } catch (Exception failed) {
                    MAIN.post(() -> {
                        if (!dialog.isShowing()) return;
                        for (View item : new View[]{send, provider, key, endpoint}) item.setEnabled(true);
                        status.setText(t("locket.dio_error"));
                    });
                }
            });
        });
    }
}
