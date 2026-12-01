package ru.uroki.widget;

import android.app.Activity;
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

        header("Домашние задания");
        hint("Предметы отсортированы по тому, какой будет раньше. ДЗ привязано к предмету — "
                + "сделал, сотри текст.");
        hwBox = new LinearLayout(this);
        hwBox.setOrientation(LinearLayout.VERTICAL);
        root.addView(hwBox);
        Button saveHw = button("Сохранить ДЗ");
        saveHw.setOnClickListener(v -> { saveHomework(); toast("ДЗ сохранено"); });

        header("Расписание");
        hint("Сначала день (Пн, Вт, Ср, Чт, Пт, Сб), под ним уроки: «08:30-09:15 Математика». "
                + "Если не указать конец, урок считается 45 минут.");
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
    }

    @Override
    protected void onPause() {
        super.onPause();
        saveHomework();
    }

    // ---------- логика ----------

    private void refreshNext() {
        Data.Next n = Data.findNext(Data.lessons(this), Calendar.getInstance());
        StringBuilder sb = new StringBuilder();
        if (n.current != null) {
            sb.append("Сейчас: ").append(n.current.subject)
              .append(" до ").append(Data.time(n.current.end)).append("\n\n");
        }
        if (n.next == null) {
            sb.append("Заполни расписание ниже 👇");
        } else {
            String hw = Data.homeworkFor(this, n.next.subject);
            sb.append("Следующий урок · ").append(Data.whenLabel(n)).append("\n")
              .append(n.next.subject).append("\n")
              .append(hw.isEmpty() ? "ДЗ не записано" : "ДЗ: " + hw);
        }
        nextCard.setText(sb.toString());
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

    private Button button(String t) {
        Button b = new Button(this);
        b.setText(t);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(8);
        root.addView(b, lp);
        return b;
    }

    private void toast(String t) {
        Toast.makeText(this, t, Toast.LENGTH_LONG).show();
    }
}
