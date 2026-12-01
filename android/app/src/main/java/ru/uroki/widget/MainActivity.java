package ru.uroki.widget;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.text.format.DateFormat;
import android.appwidget.AppWidgetManager;
import android.content.ComponentName;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class MainActivity extends Activity {

    private LinearLayout root;
    private TextView nextCard;
    private LinearLayout hwBox;
    private EditText scheduleEdit;
    private final Map<String, EditText> hwFields = new LinkedHashMap<>();
    private LinearLayout bilimBox;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setTitle("Уроки");

        ScrollView scroll = new ScrollView(this);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int p = dp(16);
        root.setPadding(p, p, p, dp(40));
        scroll.addView(root);
        setContentView(scroll);

        nextCard = new TextView(this);
        nextCard.setTextColor(0xFFFFFFFF);
        nextCard.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        nextCard.setPadding(dp(16), dp(14), dp(16), dp(14));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFF1B2140);
        bg.setCornerRadius(dp(18));
        nextCard.setBackground(bg);
        root.addView(nextCard);

        header("BilimClass");
        bilimBox = new LinearLayout(this);
        bilimBox.setOrientation(LinearLayout.VERTICAL);
        root.addView(bilimBox);
        buildBilim();

        header("Домашние задания");
        hint("Если подключён BilimClass, ДЗ берётся оттуда. Здесь можно записать своё — "
                + "оно покажется, когда в BilimClass пусто. Сделал — сотри текст.");
        hwBox = new LinearLayout(this);
        hwBox.setOrientation(LinearLayout.VERTICAL);
        root.addView(hwBox);
        Button saveHw = button("Сохранить ДЗ");
        saveHw.setOnClickListener(v -> { saveHomework(); toast("ДЗ сохранено"); });

        header("Расписание");
        hint("Нужно, только если BilimClass не подключён. Сначала день (Пн, Вт, Ср, Чт, Пт, Сб), "
                + "под ним уроки: «08:30-09:15 Математика». Без конца урок считается 45 минут.");
        scheduleEdit = new EditText(this);
        scheduleEdit.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        scheduleEdit.setGravity(Gravity.TOP);
        scheduleEdit.setMinLines(8);
        scheduleEdit.setTypeface(Typeface.MONOSPACE);
        scheduleEdit.setText(Data.getScheduleText(this));
        root.addView(scheduleEdit);
        Button saveSch = button("Сохранить расписание");
        saveSch.setOnClickListener(v -> saveSchedule());

        header("Как поставить виджет");
        hint("Долгое нажатие на пустое место главного экрана → «Виджеты» → «Уроки» → "
                + "перетащи на экран. Виджет сам переключается на следующий урок.");
        if (android.os.Build.VERSION.SDK_INT >= 26) {
            Button pin = button("Добавить виджет на экран");
            pin.setOnClickListener(v -> {
                AppWidgetManager m = getSystemService(AppWidgetManager.class);
                if (m != null && m.isRequestPinAppWidgetSupported()) {
                    m.requestPinAppWidget(new ComponentName(this, LessonWidget.class), null, null);
                } else {
                    toast("Лаунчер не умеет так — добавь через меню виджетов");
                }
            });
        }

        buildHomework();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshNext();
        if (Bilim.isStale(this)) syncNow(false);
    }

    @Override
    protected void onPause() {
        super.onPause();
        saveHomework();
    }

    // ---------- логика ----------

    private void refreshNext() {
        Data.Next n = Data.findNextAuto(this, Calendar.getInstance());
        StringBuilder sb = new StringBuilder();
        if (n.current != null) {
            sb.append("Сейчас: ").append(n.current.subject)
              .append(" до ").append(Data.time(n.current.end)).append("\n\n");
        }
        if (n.next == null) {
            sb.append("Заполни расписание ниже 👇");
        } else {
            String hw = Data.homeworkOf(this, n.next);
            sb.append("Следующий урок · ").append(Data.whenLabel(n)).append("\n")
              .append(n.next.subject).append("\n")
              .append(hw.isEmpty() ? "ДЗ не записано" : "ДЗ: " + hw);
        }
        nextCard.setText(sb.toString());
    }

    // ---------- BilimClass ----------

    private void buildBilim() {
        bilimBox.removeAllViews();
        if (!Bilim.isConnected(this)) {
            hint(bilimBox, "Войди своим логином и паролем от BilimClass — расписание и ДЗ "
                    + "будут подтягиваться сами. Данные хранятся только на этом телефоне.");
            EditText login = new EditText(this);
            login.setHint("Логин BilimClass");
            login.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
            bilimBox.addView(login);
            EditText pass = new EditText(this);
            pass.setHint("Пароль");
            pass.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
            bilimBox.addView(pass);
            Button go = button(bilimBox, "Войти");
            go.setOnClickListener(v -> {
                String l = login.getText().toString(), pw = pass.getText().toString();
                if (l.trim().isEmpty() || pw.isEmpty()) { toast("Введи логин и пароль"); return; }
                go.setEnabled(false);
                go.setText("Вхожу…");
                new Thread(() -> {
                    String err = null;
                    try {
                        Bilim.login(this, l, pw);
                        try { Bilim.sync(this); } catch (Exception e) { err = "Вошёл, но не загрузил дневник: " + e.getMessage(); }
                    } catch (Exception e) {
                        err = e.getMessage();
                        Bilim.logout(this);
                    }
                    final String fe = err;
                    runOnUiThread(() -> {
                        if (fe != null) toast(fe); else toast("BilimClass подключён");
                        afterSync();
                    });
                }).start();
            });
            return;
        }

        StringBuilder st = new StringBuilder("Подключено: ").append(Bilim.loginName(this));
        long t = Bilim.lastSync(this);
        if (t > 0) st.append("\nОбновлено: ").append(DateFormat.format("dd.MM HH:mm", t))
                .append(" · уроков: ").append(Bilim.cached(this).size());
        String err = Bilim.lastError(this);
        if (!err.isEmpty()) st.append("\n⚠ ").append(err);
        hint(bilimBox, st.toString());

        Button sync = button(bilimBox, "Обновить сейчас");
        sync.setOnClickListener(v -> { sync.setEnabled(false); sync.setText("Обновляю…"); syncNow(true); });
        Button raw = button(bilimBox, "Ответ сервера (если что-то не так)");
        raw.setOnClickListener(v -> showRaw());
        Button out = button(bilimBox, "Выйти из BilimClass");
        out.setOnClickListener(v -> { Bilim.logout(this); afterSync(); });
    }

    private void syncNow(boolean loud) {
        new Thread(() -> {
            String err = null;
            try { Bilim.sync(this); } catch (Exception e) { err = e.getMessage(); }
            final String fe = err;
            runOnUiThread(() -> {
                if (loud) toast(fe == null ? "Обновлено" : "Ошибка: " + fe);
                afterSync();
            });
        }).start();
    }

    private void afterSync() {
        buildBilim();
        LessonWidget.updateAll(this);
        refreshNext();
    }

    private void showRaw() {
        String raw = Bilim.lastRaw(this);
        if (raw.isEmpty()) raw = "(пусто — сначала нажми «Обновить сейчас»)";
        final String text = raw;
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextIsSelectable(true);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        tv.setPadding(dp(16), dp(8), dp(16), dp(8));
        ScrollView sv = new ScrollView(this);
        sv.addView(tv);
        new AlertDialog.Builder(this)
                .setTitle("Ответ BilimClass (текущая неделя)")
                .setView(sv)
                .setPositiveButton("Скопировать", (d, w) -> {
                    ClipboardManager cm = getSystemService(ClipboardManager.class);
                    if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("bilimclass", text));
                    toast("Скопировано");
                })
                .setNegativeButton("Закрыть", null)
                .show();
    }

    private void buildHomework() {
        hwBox.removeAllViews();
        hwFields.clear();
        Map<String, String> hw = Data.getHomework(this);
        List<String> subjects = Data.subjectsByNextOccurrence(Data.lessons(this),
                Calendar.getInstance());
        if (subjects.isEmpty()) hint(hwBox, "Пока нет предметов — заполни расписание.");
        for (String s : subjects) {
            TextView label = new TextView(this);
            label.setText(s);
            label.setTypeface(Typeface.DEFAULT_BOLD);
            label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
            label.setPadding(0, dp(10), 0, 0);
            hwBox.addView(label);

            EditText e = new EditText(this);
            e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                    | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
            e.setHint("Что задали?");
            String v = hw.get(Data.key(s));
            if (v != null) e.setText(v);
            hwBox.addView(e);
            hwFields.put(Data.key(s), e);
        }
    }

    private void saveHomework() {
        if (hwFields.isEmpty()) return;
        Map<String, String> hw = Data.getHomework(this);
        for (Map.Entry<String, EditText> e : hwFields.entrySet()) {
            hw.put(e.getKey(), e.getValue().getText().toString());
        }
        Data.setHomework(this, hw);
        LessonWidget.updateAll(this);
        refreshNext();
    }

    private void saveSchedule() {
        saveHomework();
        String text = scheduleEdit.getText().toString();
        List<String> errors = new ArrayList<>();
        Data.parse(text, errors);
        Data.setScheduleText(this, text);
        buildHomework();
        LessonWidget.updateAll(this);
        refreshNext();
        if (errors.isEmpty()) {
            toast("Расписание сохранено");
        } else {
            toast("Сохранено, но не понял строки:\n" + String.join("\n", errors));
        }
    }

    // ---------- UI-помощники ----------

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private void header(String t) {
        TextView h = new TextView(this);
        h.setText(t);
        h.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        h.setTypeface(Typeface.DEFAULT_BOLD);
        h.setPadding(0, dp(24), 0, dp(4));
        root.addView(h);
    }

    private void hint(String t) { hint(root, t); }

    private void hint(LinearLayout parent, String t) {
        TextView h = new TextView(this);
        h.setText(t);
        h.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        h.setTextColor(0xFF6B7280);
        parent.addView(h);
    }

    private Button button(String t) { return button(root, t); }

    private Button button(LinearLayout parent, String t) {
        Button b = new Button(this);
        b.setText(t);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(8);
        parent.addView(b, lp);
        return b;
    }

    private void toast(String t) {
        Toast.makeText(this, t, Toast.LENGTH_LONG).show();
    }
}
