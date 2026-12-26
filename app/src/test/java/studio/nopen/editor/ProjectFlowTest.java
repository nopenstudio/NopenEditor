package studio.nopen.editor;

import android.app.AlertDialog;
import android.os.Looper;
import android.content.res.Configuration;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.TextView;
import java.time.Duration;
import java.util.function.Predicate;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAlertDialog;
import studio.nopen.editor.runtime.BackgroundRuntimeHost;
import studio.nopen.editor.runtime.ConsoleLine;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, qualifiers = "w393dp-h851dp")
public class ProjectFlowTest {
    @Before public void setUp() { BackgroundRuntimeHost.INSTANCE.resetForTest(); }
    @After public void tearDown() { BackgroundRuntimeHost.INSTANCE.resetForTest(); }

    @Test public void homeEditorDrawerAndRuntimeStayConnected() throws Exception {
        try (var activity = Robolectric.buildActivity(MainActivity.class).setup()) {
            var root = activity.get().findViewById(android.R.id.content);
            create(root, "Nopen Test");
            assertNotNull(find(root, v -> label(v, "main.ns")));
            assertNotNull(find(root, v -> label(v, "{ }")));
            tap(root, "Projem");
            assertNotNull(find(root, v -> label(v, "Dosya")));
            assertNotNull(find(root, v -> label(v, "+ Klasör")));
            tap(root, "Araçlar");
            tap(root, "Proje ayarları");
            var settings = ShadowAlertDialog.getLatestAlertDialog();
            var toggle = (CheckBox) find(settings.getWindow().getDecorView(), v -> v instanceof CheckBox);
            assertNotNull(toggle);
            assertFalse(toggle.isChecked());
            toggle.performClick();
            settings.getButton(AlertDialog.BUTTON_POSITIVE).performClick();

            tap(root, "▶ Run");
            var console = (ListView) find(root, v -> v instanceof ListView);
            assertTrue(await(() -> console.getAdapter().getCount() > 0));
            assertEquals("Merhaba, Nopen!", ((ConsoleLine) console.getAdapter().getItem(0)).getText());
            tap(root, "Oyun");
            assertNotNull(find(root, v -> desc(v, "A")));
            assertNotNull(find(root, v -> desc(v, "Nopen Engine çizim yüzeyi")));
            find(root, v -> desc(v, "Görüntüyü duraklat")).performClick();
            assertNotNull(find(root, v -> desc(v, "Görüntüye devam et")));
            find(root, v -> desc(v, "Görüntüye devam et")).performClick();
            find(root, v -> desc(v, "Tel kafesi aç")).performClick();
            assertNotNull(find(root, v -> desc(v, "Tel kafesi kapat")));
            find(root, v -> desc(v, "Durdur")).performClick();
            assertFalse(find(root, v -> desc(v, "Durdur")).isEnabled());
            assertNotNull(find(root, v -> desc(v, "Oturumu yeniden başlat")));
            tap(root, "← Kod");
            find(root, v -> desc(v, "Proje Merkezi")).performClick();
            assertNotNull(find(root, v -> label(v, "Son Projeler")));
            assertNotNull(find(root, v -> label(v, "Nopen Test")));
            assertNotNull(find(root, v -> label(v, "NopenScript")));
        }
    }

    @Test public void newErrorOnGameTabCanJumpBackToCode() throws Exception {
        try (var activity = Robolectric.buildActivity(MainActivity.class).setup()) {
            var root = activity.get().findViewById(android.R.id.content);
            create(root, "Hata Testi");
            var code = (EditText) find(root, v -> desc(v, "NopenScript kodu"));
            code.setText("// yorum\ngeçersiz");
            tap(root, "▶ Run");
            tap(root, "Oyun");
            assertNull(find(root, v -> desc(v, "A")));
            assertTrue(await(() -> find(root, v -> desc(v, "Konsol, yeni hata")) != null));
            find(root, v -> desc(v, "Konsol, yeni hata")).performClick();
            assertNull(find(root, v -> desc(v, "Konsol, yeni hata")));
            var console = (ListView) find(root, v -> v instanceof ListView);
            assertTrue(await(() -> console.getAdapter().getCount() == 1));
            console.performItemClick(new View(activity.get()), 0, 0);
            assertEquals("// yorum\n".length(), code.getSelectionStart());
        }
    }

    @Test public void reopensSavedCodeAndSelectionAfterActivityRestart() throws Exception {
        try (var activity = Robolectric.buildActivity(MainActivity.class).setup()) {
            var root = activity.get().findViewById(android.R.id.content);
            create(root, "Kalıcı Proje");
            var code = (EditText) find(root, v -> desc(v, "NopenScript kodu"));
            code.setText("test kodu");
            find(root, v -> desc(v, "Geri al")).performClick();
            assertTrue(code.getText().toString().contains("Merhaba"));
            find(root, v -> desc(v, "Yinele")).performClick();
            assertEquals("test kodu", code.getText().toString());
            code.setSelection(1, 4);
            tap(root, "Kaydet");
            activity.pause().stop();
        }
        try (var activity = Robolectric.buildActivity(MainActivity.class).setup()) {
            var root = activity.get().findViewById(android.R.id.content);
            var title = find(root, v -> label(v, "Kalıcı Proje"));
            assertNotNull(title);
            View card = title;
            while (!card.isClickable()) card = (View) card.getParent();
            card.performClick();
            var code = (EditText) find(root, v -> desc(v, "NopenScript kodu"));
            assertEquals("test kodu", code.getText().toString());
            assertEquals(1, code.getSelectionStart());
            assertEquals(4, code.getSelectionEnd());
        }
    }

    @Test public void keepsTwoTabsAndPreservesBackgroundInputSession() throws Exception {
        try (var activity = Robolectric.buildActivity(MainActivity.class).setup()) {
            var root = activity.get().findViewById(android.R.id.content);
            create(root, "Sekme Projesi");
            var code = (EditText) find(root, v -> desc(v, "NopenScript kodu"));
            code.setText("satir_oku.");
            tap(root, "Projem");
            tap(root, "Dosya");
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            var dialog = ShadowAlertDialog.getLatestAlertDialog();
            ((EditText) find(dialog.getWindow().getDecorView(), v -> v instanceof EditText)).setText("ikinci");
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            assertFalse(dialog.isShowing());
            code.setText("ikinci sekme");
            find(root, v -> desc(v, "src/main.ns")).performClick();
            assertEquals("satir_oku.", code.getText().toString());
            tap(root, "▶ Run");
            assertTrue(await(() -> find(root, v -> desc(v, "Gönder") && v.isEnabled()) != null));
            // Switching away to another app (onPause -> onStop) MUST keep the running session alive.
            activity.pause().stop().restart().start().resume();
            assertNotNull(find(root, v -> v instanceof TextView t && t.getText().toString().contains("Girdi bekleniyor")));
            assertTrue(find(root, v -> desc(v, "Gönder")).isEnabled());
            // Explicit user stop via ■ Durdur cancels the session cleanly.
            find(root, v -> desc(v, "Durdur")).performClick();
            assertNotNull(find(root, v -> v instanceof TextView t && t.getText().toString().contains("Durduruldu")));
            assertFalse(find(root, v -> desc(v, "Gönder")).isEnabled());
            tap(root, "← Kod");
            find(root, v -> desc(v, "ikinci.ns")).performClick();
            assertEquals("ikinci sekme", code.getText().toString());
        }
    }

    @Test public void retainsCodeAndReachableControlsInLandscapeAtLargeFont() throws Exception {
        try (var activity = Robolectric.buildActivity(MainActivity.class).setup()) {
            var root = activity.get().findViewById(android.R.id.content);
            create(root, "Yön Testi");
            var code = (EditText) find(root, v -> desc(v, "NopenScript kodu"));
            code.setText("// yön değişimi");
            var landscape = new Configuration(activity.get().getResources().getConfiguration());
            landscape.orientation = Configuration.ORIENTATION_LANDSCAPE;
            landscape.screenWidthDp = 640;
            landscape.screenHeightDp = 360;
            landscape.fontScale = 1.35f;
            activity.configurationChange(landscape);
            root = activity.get().findViewById(android.R.id.content);
            assertEquals("// yön değişimi", ((EditText) find(root, v -> desc(v, "NopenScript kodu"))).getText().toString());
            tap(root, "▶ Run");
            tap(root, "Oyun");
            assertNotNull(find(root, v -> label(v, "Görsel önizleme • Motor bağlı değil")));
            assertNotNull(find(root, v -> desc(v, "Oturumu yeniden başlat")));
            assertNull(find(root, v -> v instanceof TextView t && t.getText().toString().contains("60 FPS")));
        }
    }

    private static void create(View root, String name) {
        assertNotNull(find(root, v -> label(v, "Son Projeler")));
        tap(root, "+ Yeni Proje");
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        var dialog = ShadowAlertDialog.getLatestAlertDialog();
        var field = (EditText) find(dialog.getWindow().getDecorView(), v -> v instanceof EditText);
        field.setText(name);
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertFalse("Project creation dialog still open: " + field.getError(), dialog.isShowing());
    }

    private static void tap(View root, String value) {
        View view = find(root, v -> label(v, value));
        assertNotNull("Missing " + value, view);
        view.performClick();
    }

    private static boolean await(java.util.function.BooleanSupplier ready) throws Exception {
        for (int i = 0; i < 30; i++) {
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(25));
            if (ready.getAsBoolean()) return true;
            Thread.sleep(20);
        }
        return false;
    }

    private static boolean label(View view, String text) {
        return view instanceof TextView value && text.contentEquals(value.getText());
    }

    private static boolean desc(View view, String text) {
        return view.getContentDescription() != null && text.contentEquals(view.getContentDescription());
    }

    private static View find(View view, Predicate<View> predicate) {
        if (view.getVisibility() != View.VISIBLE) return null;
        if (predicate.test(view)) return view;
        if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                var child = find(group.getChildAt(i), predicate);
                if (child != null) return child;
            }
        }
        return null;
    }
}
