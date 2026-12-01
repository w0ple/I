package ru.uroki.widget;

import android.app.Activity;
import android.app.AlertDialog;
import android.appwidget.AppWidgetManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Bundle;
import android.text.InputType;
import android.text.TextUtils;
import android.text.format.DateFormat;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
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

    private static final Typeface MEDIUM = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    private static final Typeface BLACK = Typeface.create("sans-serif-black", Typeface.NORMAL);

    private LinearLayout root;
    private TextView dateView;
    private LinearLayout heroBox, planBox, bilimBox, hwBox, scheduleBody;
    private EditText scheduleEdit;
    private TextView scheduleChevron;
    private final Map<String, EditText> hwFields = new LinkedHashMap<>();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(20), dp(20), dp(48));
        scroll.addView(root);
        setContentView(scroll);

        // Шапка
        TextView title = text("Уроки", 32, R.color.text, BLACK);
        root.addView(title);
        dateView = text("", 15, R.color.muted, MEDIUM);
        root.addView(dateView);

        heroBox = vbox();
        ((LinearLayout.LayoutParams) lp(heroBox)).topMargin = dp(18);
        root.addView(heroBox, lp(heroBox));

        planBox = vbox();
        root.addView(planBox);

        // BilimClass
        section("BilimClass");
        bilimBox = card();
        root.addView(bilimBox, cardLp());
        buildBilim();

        // Свои заметки к ДЗ
        section("Свои заметки к ДЗ");
        hwBox = card();
        root.addView(hwBox, cardLp());
        buildHomework();

        // Ручное расписание (сворачивается)
        LinearLayout schedCard = card();
        root.addView(schedCard, cardLp());
        LinearLayout schedHead = new LinearLayout(this);
        schedHead.setGravity(Gravity.CENTER_VERTICAL);
        TextView schedTitle = text("Ручное расписание", 17, R.color.text, MEDIUM);
        schedHead.addView(schedTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        scheduleChevron = text("▾", 18, R.color.muted, MEDIUM);
        schedHead.addView(scheduleChevron);
        schedCard.addView(schedHead);
        scheduleBody = vbox();
        schedCard.addView(scheduleBody);
        scheduleBody.addView(hint("Нужно, только если BilimClass не подключён. Сначала день "
                + "(Пн, Вт, Ср, Чт, Пт, Сб), под ним уроки: «08:30-09:15 Математика»."), topMargin(dp(8)));
        scheduleEdit = field("", 8);
        scheduleEdit.setTypeface(Typeface.MONOSPACE);
        scheduleEdit.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        scheduleEdit.setText(Data.getScheduleText(this));
        scheduleBody.addView(scheduleEdit, topMargin(dp(10)));
        TextView saveSch = button("Сохранить расписание", true);
        saveSch.setOnClickListener(v -> saveSchedule());
        scheduleBody.addView(saveSch, topMargin(dp(10)));
        setScheduleOpen(!Bilim.isConnected(this));
        schedHead.setOnClickListener(v -> setScheduleOpen(scheduleBody.getVisibility() != View.VISIBLE));

        // Виджет
        section("Виджет");
        LinearLayout wCard = card();
        root.addView(wCard, cardLp());
        wCard.addView(hint("Долгое нажатие на главный экран → «Виджеты» → «Уроки». "
                + "Виджет сам переключается на следующий урок."));
        TextView pin = button("Добавить виджет на экран", false);
        pin.setOnClickListener(v -> {
            AppWidgetManager m = getSystemService(AppWidgetManager.class);
            if (m != null && m.isRequestPinAppWidgetSupported()) {
                m.requestPinAppWidget(new ComponentName(this, LessonWidget.class), null, null);
            } else {
                toast("Лаунчер не умеет так — добавь через меню виджетов");
            }
        });
        wCard.addView(pin, topMargin(dp(12)));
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

    // ---------- верх: следующий урок и план дня ----------

    private void refreshNext() {
        Calendar now = Calendar.getInstance();
        String d = Data.dateLabel(now);
        dateView.setText(Character.toUpperCase(d.charAt(0)) + d.substring(1));

        Data.Next n = Data.findNextAuto(this, now);
        buildHero(n);
        buildPlan(Data.dayPlan(this, now), n);
    }

    private void buildHero(Data.Next n) {
        heroBox.removeAllViews();
        LinearLayout hero = vbox();
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0xFF3F51D9, 0xFF7B45E3});
        g.setCornerRadius(dp(26));
        hero.setBackground(g);
        hero.setPadding(dp(20), dp(18), dp(20), dp(20));
        hero.setElevation(dp(6));
        heroBox.addView(hero, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView chip = text(n.next == null ? "УРОКИ" : "СЛЕДУЮЩИЙ УРОК", 11, 0, MEDIUM);
        chip.setTextColor(0xFFFFFFFF);
        chip.setLetterSpacing(0.08f);
        chip.setPadding(dp(10), dp(4), dp(10), dp(4));
        chip.setBackground(round(0x33FFFFFF, dp(100)));
        top.addView(chip);
        TextView when = text(n.next == null ? "" : Data.dayWord(n) + " · " + Data.time(n.next.start), 15, 0, MEDIUM);
        when.setTextColor(0xFFFFFFFF);
        when.setGravity(Gravity.END);
        top.addView(when, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        hero.addView(top);

        TextView subject = text(n.next == null ? "Нет расписания" : n.next.subject, 30, 0, BLACK);
        subject.setTextColor(0xFFFFFFFF);
        subject.setMaxLines(2);
        subject.setEllipsize(TextUtils.TruncateAt.END);
        hero.addView(subject, topMargin(dp(12)));

        if (n.next != null) {
            TextView range = text(Data.time(n.next.start) + " – " + Data.time(n.next.end), 14, 0, null);
            range.setTextColor(0xCCFFFFFF);
            hero.addView(range);
        }

        LinearLayout hwCard = vbox();
        hwCard.setBackground(round(0x24FFFFFF, dp(18)));
        hwCard.setPadding(dp(14), dp(12), dp(14), dp(14));
        TextView hwLabel = text("ДОМАШНЕЕ ЗАДАНИЕ", 10, 0, MEDIUM);
        hwLabel.setTextColor(0xFFC8CEFF);
        hwLabel.setLetterSpacing(0.1f);
        hwCard.addView(hwLabel);
        String hw = n.next == null
                ? "Подключи BilimClass или заполни расписание ниже"
                : Data.homeworkOf(this, n.next);
        TextView hwText = text(hw.isEmpty() ? "Не задано 🎉" : hw, 16, 0, null);
        hwText.setTextColor(0xFFFFFFFF);
        hwText.setLineSpacing(dp(2), 1f);
        hwCard.addView(hwText, topMargin(dp(4)));
        hero.addView(hwCard, topMargin(dp(14)));

        if (n.current != null) {
            TextView now = text("●  Сейчас " + n.current.subject + " · до " + Data.time(n.current.end), 13, 0, null);
            now.setTextColor(0xFFE3E6FF);
            hero.addView(now, topMargin(dp(12)));
        }
    }

    private void buildPlan(Data.DayPlan plan, Data.Next n) {
        planBox.removeAllViews();
        if (plan.lessons.isEmpty()) return;

        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.BOTTOM);
        head.setPadding(dp(4), dp(28), dp(4), dp(10));
        head.addView(text(plan.title, 20, R.color.text, BLACK));
        TextView sub = text("  " + plan.subtitle, 14, R.color.muted, null);
        head.addView(sub);
        planBox.addView(head);

        LinearLayout c = card();
        c.setPadding(dp(8), dp(6), dp(8), dp(6));
        planBox.addView(c, cardLp());

        for (int i = 0; i < plan.lessons.size(); i++) {
            Data.Lesson l = plan.lessons.get(i);
            boolean isNext = n.next != null && same(l, n.next);
            boolean isNow = n.current != null && same(l, n.current);

            LinearLayout row = new LinearLayout(this);
            row.setPadding(dp(10), dp(12), dp(10), dp(12));
            if (isNext || isNow) row.setBackground(round(color(R.color.accent_soft), dp(16)));

            LinearLayout times = vbox();
            times.addView(text(Data.time(l.start), 15, isNext || isNow ? R.color.accent : R.color.text, MEDIUM));
            times.addView(text(Data.time(l.end), 12, R.color.muted, null));
            row.addView(times, new LinearLayout.LayoutParams(dp(54), ViewGroup.LayoutParams.WRAP_CONTENT));

            View bar = new View(this);
            bar.setBackground(round(isNext || isNow ? color(R.color.accent) : color(R.color.divider), dp(2)));
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(dp(3), ViewGroup.LayoutParams.MATCH_PARENT);
            blp.setMarginEnd(dp(12));
            row.addView(bar, blp);

            LinearLayout info = vbox();
            LinearLayout titleRow = new LinearLayout(this);
            titleRow.setGravity(Gravity.CENTER_VERTICAL);
            TextView subj = text(l.subject, 16, R.color.text, MEDIUM);
            subj.setMaxLines(1);
            subj.setEllipsize(TextUtils.TruncateAt.END);
            titleRow.addView(subj, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            if (isNow || isNext) {
                TextView tag = text(isNow ? "сейчас" : "далее", 11, 0, MEDIUM);
                tag.setTextColor(0xFFFFFFFF);
                tag.setPadding(dp(8), dp(2), dp(8), dp(2));
                tag.setBackground(round(color(R.color.accent), dp(100)));
                titleRow.addView(tag);
            }
            info.addView(titleRow);
            String hw = Data.homeworkOf(this, l);
            TextView hwv = text(hw.isEmpty() ? "ДЗ не задано" : hw, 13, R.color.muted, null);
            hwv.setMaxLines(3);
            hwv.setEllipsize(TextUtils.TruncateAt.END);
            info.addView(hwv, topMargin(dp(2)));
            row.addView(info, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

            c.addView(row);
        }
    }

    private static boolean same(Data.Lesson a, Data.Lesson b) {
        return a.day == b.day && a.start == b.start && a.subject.equals(b.subject);
    }

    // ---------- BilimClass ----------

    private void buildBilim() {
        bilimBox.removeAllViews();
        boolean on = Bilim.isConnected(this);

        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView name = text(on ? Bilim.loginName(this) : "Электронный дневник", 17, R.color.text, MEDIUM);
        name.setMaxLines(1);
        name.setEllipsize(TextUtils.TruncateAt.END);
        head.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView status = text(on ? "● подключено" : "не подключено", 12, on ? R.color.ok : R.color.muted, MEDIUM);
        status.setPadding(dp(10), dp(4), dp(10), dp(4));
        status.setBackground(round(color(on ? R.color.ok_soft : R.color.field), dp(100)));
        head.addView(status);
        bilimBox.addView(head);

        if (!on) {
            bilimBox.addView(hint("Войди в BilimClass на их странице (пароль приложение не видит) "
                    + "и открой «Дневник». Дальше расписание и ДЗ будут подтягиваться сами."), topMargin(dp(8)));
            TextView go = button("Войти через BilimClass", true);
            go.setOnClickListener(v -> startActivityForResult(new Intent(this, LoginActivity.class), 1));
            bilimBox.addView(go, topMargin(dp(14)));
            return;
        }

        StringBuilder st = new StringBuilder();
        long t = Bilim.lastSync(this);
        if (t > 0) st.append("Обновлено ").append(DateFormat.format("dd.MM в HH:mm", t))
                .append(" · уроков: ").append(Bilim.cached(this).size());
        else st.append("Ещё не загружено");
        bilimBox.addView(hint(st.toString()), topMargin(dp(6)));
        String err = Bilim.lastError(this);
        if (!err.isEmpty()) {
            TextView e = text("⚠ " + err, 13, R.color.warn, null);
            e.setMaxLines(4);
            e.setEllipsize(TextUtils.TruncateAt.END);
            bilimBox.addView(e, topMargin(dp(6)));
        }

        LinearLayout row = new LinearLayout(this);
        TextView sync = button("Обновить", true);
        sync.setOnClickListener(v -> { sync.setText("Обновляю…"); sync.setEnabled(false); syncNow(true); });
        row.addView(sync, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView site = button(Bilim.hasDiaryUrl(this) ? "Дневник на сайте" : "Открыть дневник", false);
        site.setOnClickListener(v -> startActivityForResult(new Intent(this, LoginActivity.class), 1));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        slp.setMarginStart(dp(10));
        row.addView(site, slp);
        bilimBox.addView(row, topMargin(dp(14)));

        LinearLayout links = new LinearLayout(this);
        links.setGravity(Gravity.CENTER);
        TextView raw = link("Ответ сервера");
        raw.setOnClickListener(v -> showRaw());
        links.addView(raw);
        TextView out = link("Выйти");
        out.setOnClickListener(v -> { Bilim.logout(this); afterSync(); });
        links.addView(out);
        bilimBox.addView(links, topMargin(dp(6)));
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == 1) {
            afterSync();
            if (resultCode == RESULT_OK) syncNow(false); // догрузить следующую неделю
        }
    }

    private void syncNow(boolean loud) {
        new Thread(() -> {
            String err = null;
            try { Bilim.sync(this); } catch (Exception e) { err = e.getMessage(); }
            final String fe = err;
            runOnUiThread(() -> {
                if (isFinishing()) return;
                if (loud) {
                    if (fe == null) toast("Обновлено");
                    else new AlertDialog.Builder(this).setTitle("Ошибка BilimClass").setMessage(fe)
                            .setPositiveButton("OK", null).show();
                }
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
        String raw = Bilim.lastRaw(this) + "\n\n--- запросы сайта ---\n" + Bilim.requestLog(this)
                + "\n\n--- данные сайта (токены скрыты) ---\n" + Bilim.storageDump(this);
        final String text = raw;
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextIsSelectable(true);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        tv.setPadding(dp(20), dp(8), dp(20), dp(8));
        ScrollView sv = new ScrollView(this);
        sv.addView(tv);
        new AlertDialog.Builder(this)
                .setTitle("Ответ BilimClass")
                .setView(sv)
                .setPositiveButton("Скопировать", (d, w) -> {
                    ClipboardManager cm = getSystemService(ClipboardManager.class);
                    if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("bilimclass", text));
                    toast("Скопировано");
                })
                .setNegativeButton("Закрыть", null)
                .show();
    }

    // ---------- ДЗ и ручное расписание ----------

    private void buildHomework() {
        hwBox.removeAllViews();
        hwFields.clear();
        hwBox.addView(hint("Если в BilimClass к уроку ничего нет, покажется то, что ты запишешь тут. "
                + "Сделал — сотри."));
        Map<String, String> hw = Data.getHomework(this);
        List<String> subjects = new ArrayList<>(Data.subjectsByNextOccurrence(Data.lessons(this), Calendar.getInstance()));
        if (Bilim.isConnected(this)) {
            // предметы из BilimClass в порядке ближайших уроков
            List<String> fromBilim = new ArrayList<>();
            String today = Bilim.ymd(Calendar.getInstance());
            for (Bilim.Item it : Bilim.cached(this))
                if (it.date.compareTo(today) >= 0 && !containsKey(fromBilim, it.subject)) fromBilim.add(it.subject);
            if (!fromBilim.isEmpty()) subjects = fromBilim;
        }
        for (String s : subjects) {
            hwBox.addView(text(s, 14, R.color.text, MEDIUM), topMargin(dp(14)));
            EditText e = field("Что задали?", 1);
            String v = hw.get(Data.key(s));
            if (v != null) e.setText(v);
            hwBox.addView(e, topMargin(dp(6)));
            hwFields.put(Data.key(s), e);
        }
        if (!subjects.isEmpty()) {
            TextView save = button("Сохранить", false);
            save.setOnClickListener(v -> { saveHomework(); toast("Сохранено"); });
            hwBox.addView(save, topMargin(dp(14)));
        }
    }

    private static boolean containsKey(List<String> list, String s) {
        for (String x : list) if (Data.key(x).equals(Data.key(s))) return true;
        return false;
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
        if (errors.isEmpty()) toast("Расписание сохранено");
        else toast("Сохранено, но не понял строки:\n" + String.join("\n", errors));
    }

    private void setScheduleOpen(boolean open) {
        scheduleBody.setVisibility(open ? View.VISIBLE : View.GONE);
        scheduleChevron.setText(open ? "▴" : "▾");
    }

    // ---------- UI-помощники ----------

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private int color(int res) {
        return getColor(res);
    }

    private GradientDrawable round(int color, int radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(radius);
        return d;
    }

    private LinearLayout vbox() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    private ViewGroup.LayoutParams lp(View v) {
        if (v.getLayoutParams() == null) {
            v.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        return v.getLayoutParams();
    }

    private LinearLayout.LayoutParams topMargin(int px) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        p.topMargin = px;
        return p;
    }

    private LinearLayout card() {
        LinearLayout c = vbox();
        c.setBackground(round(color(R.color.card), dp(22)));
        c.setPadding(dp(18), dp(16), dp(18), dp(18));
        c.setElevation(dp(1));
        return c;
    }

    private LinearLayout.LayoutParams cardLp() {
        LinearLayout.LayoutParams p = topMargin(0);
        p.bottomMargin = dp(4);
        return p;
    }

    private void section(String t) {
        TextView h = text(t, 20, R.color.text, BLACK);
        h.setPadding(dp(4), dp(28), dp(4), dp(10));
        root.addView(h);
    }

    private TextView text(String t, int sp, int colorRes, Typeface tf) {
        TextView v = new TextView(this);
        v.setText(t);
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        if (colorRes != 0) v.setTextColor(color(colorRes));
        if (tf != null) v.setTypeface(tf);
        return v;
    }

    private TextView hint(String t) {
        TextView v = text(t, 14, R.color.muted, null);
        v.setLineSpacing(dp(2), 1f);
        return v;
    }

    private TextView link(String t) {
        TextView v = text(t, 14, R.color.accent, MEDIUM);
        v.setPadding(dp(14), dp(10), dp(14), dp(6));
        return v;
    }

    private TextView button(String t, boolean primary) {
        TextView b = text(t, 15, 0, MEDIUM);
        b.setGravity(Gravity.CENTER);
        b.setMaxLines(1);
        b.setEllipsize(TextUtils.TruncateAt.END);
        b.setPadding(dp(16), dp(14), dp(16), dp(14));
        Drawable bg;
        if (primary) {
            GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                    new int[]{color(R.color.accent), color(R.color.accent2)});
            g.setCornerRadius(dp(16));
            bg = g;
            b.setTextColor(0xFFFFFFFF);
        } else {
            bg = round(color(R.color.accent_soft), dp(16));
            b.setTextColor(color(R.color.accent));
        }
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), bg, null));
        b.setClickable(true);
        return b;
    }

    private EditText field(String hint, int minLines) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        e.setMinLines(minLines);
        e.setGravity(Gravity.TOP | Gravity.START);
        e.setTextColor(color(R.color.text));
        e.setHintTextColor(color(R.color.muted));
        e.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        e.setBackground(round(color(R.color.field), dp(14)));
        e.setPadding(dp(14), dp(12), dp(14), dp(12));
        return e;
    }

    private void toast(String t) {
        Toast.makeText(this, t, Toast.LENGTH_LONG).show();
    }
}
