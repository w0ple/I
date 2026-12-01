package ru.uroki.widget;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Расписание, домашние задания и поиск следующего урока. */
public final class Data {

    public static final String[] DAY_SHORT = {"", "Пн", "Вт", "Ср", "Чт", "Пт", "Сб", "Вс"};
    private static final String[] DAY_ACC = {"", "в понедельник", "во вторник", "в среду",
            "в четверг", "в пятницу", "в субботу", "в воскресенье"};

    public static final String SAMPLE =
            "Пн\n08:30-09:15 Математика\n09:25-10:10 Русский язык\n10:20-11:05 Английский\n\n"
          + "Вт\n08:30-09:15 Физика\n09:25-10:10 Литература\n\n"
          + "Ср\n08:30-09:15 История\n09:25-10:10 Математика\n";

    private static final String PREFS = "uroki";
    private static final int DEFAULT_LEN = 45;
    private static final Pattern LESSON = Pattern.compile(
            "^(\\d{1,2})[:.](\\d{2})(?:\\s*[-–—]\\s*(\\d{1,2})[:.](\\d{2}))?\\s+(.+)$");

    public static final class Lesson {
        public final int day;      // 1 = Пн … 7 = Вс
        public final int start;    // минуты от полуночи
        public final int end;
        public final String subject;
        public String homework; // из BilimClass (null — брать ручное ДЗ по предмету)

        Lesson(int day, int start, int end, String subject) {
            this.day = day; this.start = start; this.end = end; this.subject = subject;
        }
    }

    /** Результат поиска: текущий урок (может быть null) и следующий (может быть null). */
    public static final class Next {
        public Lesson current;
        public Lesson next;
        public int nextOffsetDays;  // 0 — сегодня, 1 — завтра …
        public long nextChangeAt;   // когда виджет нужно обновить (System.currentTimeMillis)
    }

    // ---------- хранение ----------

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static String getScheduleText(Context c) {
        return prefs(c).getString("schedule", SAMPLE);
    }

    public static void setScheduleText(Context c, String text) {
        prefs(c).edit().putString("schedule", text).apply();
    }

    public static Map<String, String> getHomework(Context c) {
        Map<String, String> map = new LinkedHashMap<>();
        try {
            JSONObject o = new JSONObject(prefs(c).getString("hw", "{}"));
            Iterator<String> it = o.keys();
            while (it.hasNext()) {
                String k = it.next();
                map.put(k, o.optString(k, ""));
            }
        } catch (Exception ignored) { }
        return map;
    }

    public static void setHomework(Context c, Map<String, String> map) {
        JSONObject o = new JSONObject();
        try {
            for (Map.Entry<String, String> e : map.entrySet()) {
                String v = e.getValue().trim();
                if (!v.isEmpty()) o.put(e.getKey(), v);
            }
        } catch (Exception ignored) { }
        prefs(c).edit().putString("hw", o.toString()).apply();
    }

    public static String key(String subject) {
        return subject.trim().toLowerCase(Locale.ROOT);
    }

    public static String homeworkFor(Context c, String subject) {
        String v = getHomework(c).get(key(subject));
        return v == null ? "" : v;
    }

    // ---------- разбор расписания ----------

    private static int parseDay(String line) {
        String s = line.trim().toLowerCase(Locale.ROOT).replace(":", "").replace(".", "");
        if (s.isEmpty() || s.length() > 12) return 0;
        String[][] names = {
                {}, {"пн", "понедельник"}, {"вт", "вторник"}, {"ср", "среда"},
                {"чт", "четверг"}, {"пт", "пятница"}, {"сб", "суббота"}, {"вс", "воскресенье"}};
        for (int d = 1; d <= 7; d++)
            for (String n : names[d])
                if (s.equals(n)) return d;
        return 0;
    }

    /** Разбирает текст расписания. В errors (если не null) складываются непонятные строки. */
    public static List<Lesson> parse(String text, List<String> errors) {
        List<Lesson> list = new ArrayList<>();
        int day = 0;
        for (String raw : text.split("\n")) {
            String line = raw.trim();
            if (line.isEmpty()) continue;
            int d = parseDay(line);
            if (d != 0) { day = d; continue; }
            Matcher m = LESSON.matcher(line);
            if (day != 0 && m.matches()) {
                int sh = Integer.parseInt(m.group(1)), sm = Integer.parseInt(m.group(2));
                int start = sh * 60 + sm;
                int end = start + DEFAULT_LEN;
                if (m.group(3) != null) {
                    end = Integer.parseInt(m.group(3)) * 60 + Integer.parseInt(m.group(4));
                }
                if (sh < 24 && sm < 60 && end > start) {
                    list.add(new Lesson(day, start, end, m.group(5).trim()));
                    continue;
                }
            }
            if (errors != null) errors.add(day == 0 ? line + "  (сначала укажи день: Пн, Вт…)" : line);
        }
        Collections.sort(list, (a, b) -> a.day != b.day ? a.day - b.day : a.start - b.start);
        return list;
    }

    public static List<Lesson> lessons(Context c) {
        return parse(getScheduleText(c), null);
    }

    /** Уникальные предметы, отсортированные по тому, какой будет раньше. */
    public static List<String> subjectsByNextOccurrence(List<Lesson> lessons, Calendar now) {
        int today = dayOf(now), min = minutesOf(now);
        Map<String, Integer> best = new LinkedHashMap<>();
        Map<String, String> display = new LinkedHashMap<>();
        for (Lesson l : lessons) {
            int offset = (l.day - today + 7) % 7;
            if (offset == 0 && l.start <= min) offset = 7;
            int rank = offset * 1440 + l.start;
            String k = key(l.subject);
            if (!best.containsKey(k) || best.get(k) > rank) best.put(k, rank);
            if (!display.containsKey(k)) display.put(k, l.subject);
        }
        List<String> keys = new ArrayList<>(best.keySet());
        Collections.sort(keys, (a, b) -> best.get(a) - best.get(b));
        List<String> out = new ArrayList<>();
        for (String k : keys) out.add(display.get(k));
        return out;
    }

    // ---------- следующий урок ----------

    static int dayOf(Calendar c) {
        int d = c.get(Calendar.DAY_OF_WEEK); // Вс = 1
        return d == Calendar.SUNDAY ? 7 : d - 1;
    }

    static int minutesOf(Calendar c) {
        return c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE);
    }

    public static Next findNext(List<Lesson> lessons, Calendar now) {
        Next r = new Next();
        int today = dayOf(now), min = minutesOf(now);

        for (Lesson l : lessons)
            if (l.day == today && l.start <= min && min < l.end) r.current = l;

        outer:
        for (int offset = 0; offset <= 7; offset++) {
            int day = (today - 1 + offset) % 7 + 1;
            for (Lesson l : lessons) {
                if (l.day != day) continue;
                if (offset == 0 && l.start <= min) continue;
                r.next = l;
                r.nextOffsetDays = offset;
                break outer;
            }
        }

        // Ближайший момент, когда картинка поменяется: начало следующего урока,
        // конец текущего или полночь (меняется «сегодня/завтра»).
        Calendar midnight = (Calendar) now.clone();
        midnight.add(Calendar.DAY_OF_MONTH, 1);
        midnight.set(Calendar.HOUR_OF_DAY, 0);
        midnight.set(Calendar.MINUTE, 0);
        midnight.set(Calendar.SECOND, 5);
        long t = midnight.getTimeInMillis();
        if (r.next != null && r.nextOffsetDays == 0) t = Math.min(t, at(now, r.next.start));
        if (r.current != null) t = Math.min(t, at(now, r.current.end));
        r.nextChangeAt = t;
        return r;
    }

    private static long at(Calendar now, int minutes) {
        Calendar c = (Calendar) now.clone();
        c.set(Calendar.HOUR_OF_DAY, minutes / 60);
        c.set(Calendar.MINUTE, minutes % 60);
        c.set(Calendar.SECOND, 1);
        c.set(Calendar.MILLISECOND, 0);
        return c.getTimeInMillis();
    }

    /** Следующий урок: из BilimClass, если подключён и есть данные, иначе из ручного расписания. */
    public static Next findNextAuto(Context c, Calendar now) {
        if (Bilim.isConnected(c)) {
            Next n = findNextDated(Bilim.cached(c), now);
            if (n.next != null || n.current != null) return n;
        }
        return findNext(lessons(c), now);
    }

    /** ДЗ к уроку: из BilimClass, а если там пусто — то, что записано вручную. */
    public static String homeworkOf(Context c, Lesson l) {
        if (l.homework != null && !l.homework.isEmpty()) return l.homework;
        return homeworkFor(c, l.subject);
    }

    static Next findNextDated(List<Bilim.Item> items, Calendar now) {
        Next r = new Next();
        String today = Bilim.ymd(now);
        int min = minutesOf(now);
        for (Bilim.Item it : items) {
            int cmp = it.date.compareTo(today);
            if (cmp == 0 && it.start <= min && min < it.end) r.current = toLesson(it);
            if (r.next == null && (cmp > 0 || (cmp == 0 && it.start > min))) {
                r.next = toLesson(it);
                r.nextOffsetDays = daysBetween(now, it.date);
            }
        }
        Calendar midnight = (Calendar) now.clone();
        midnight.add(Calendar.DAY_OF_MONTH, 1);
        midnight.set(Calendar.HOUR_OF_DAY, 0);
        midnight.set(Calendar.MINUTE, 0);
        midnight.set(Calendar.SECOND, 5);
        long t = midnight.getTimeInMillis();
        if (r.next != null && r.nextOffsetDays == 0) t = Math.min(t, at(now, r.next.start));
        if (r.current != null) t = Math.min(t, at(now, r.current.end));
        r.nextChangeAt = t;
        return r;
    }

    private static Lesson toLesson(Bilim.Item it) {
        Calendar c = Calendar.getInstance();
        c.set(Integer.parseInt(it.date.substring(0, 4)), Integer.parseInt(it.date.substring(5, 7)) - 1,
                Integer.parseInt(it.date.substring(8, 10)));
        Lesson l = new Lesson(dayOf(c), it.start, it.end, it.subject);
        l.homework = it.homework;
        return l;
    }

    private static int daysBetween(Calendar now, String ymd) {
        Calendar a = (Calendar) now.clone();
        a.set(Calendar.HOUR_OF_DAY, 12); a.set(Calendar.MINUTE, 0);
        Calendar b = (Calendar) a.clone();
        b.set(Integer.parseInt(ymd.substring(0, 4)), Integer.parseInt(ymd.substring(5, 7)) - 1,
                Integer.parseInt(ymd.substring(8, 10)));
        return (int) Math.round((b.getTimeInMillis() - a.getTimeInMillis()) / 86400000.0);
    }

    private static final String[] MONTH_GEN = {"января", "февраля", "марта", "апреля", "мая", "июня",
            "июля", "августа", "сентября", "октября", "ноября", "декабря"};
    private static final String[] DAY_FULL = {"", "понедельник", "вторник", "среда", "четверг",
            "пятница", "суббота", "воскресенье"};

    /** «понедельник, 1 декабря» */
    public static String dateLabel(Calendar c) {
        return DAY_FULL[dayOf(c)] + ", " + c.get(Calendar.DAY_OF_MONTH) + " " + MONTH_GEN[c.get(Calendar.MONTH)];
    }

    /** «Сегодня» / «Завтра» / «В среду» для следующего урока. */
    public static String dayWord(Next n) {
        if (n.next == null) return "";
        if (n.nextOffsetDays == 0) return "Сегодня";
        if (n.nextOffsetDays == 1) return "Завтра";
        String d = DAY_ACC[n.next.day];
        return Character.toUpperCase(d.charAt(0)) + d.substring(1);
    }

    /** Уроки ближайшего учебного дня (сегодня, если уроки ещё идут). */
    public static final class DayPlan {
        public String title = "";
        public String subtitle = "";
        public final List<Lesson> lessons = new ArrayList<>();
    }

    public static DayPlan dayPlan(Context c, Calendar now) {
        DayPlan plan = new DayPlan();
        List<Bilim.Item> items = Bilim.isConnected(c) ? Bilim.cached(c) : new ArrayList<>();
        Next nb = findNextDated(items, now);
        boolean bilim = nb.next != null || nb.current != null;
        Next n = bilim ? nb : findNext(lessons(c), now);
        int offset = n.current != null ? 0 : (n.next != null ? n.nextOffsetDays : -1);
        if (offset < 0) return plan;

        Calendar target = (Calendar) now.clone();
        target.add(Calendar.DAY_OF_MONTH, offset);
        if (bilim) {
            String d = Bilim.ymd(target);
            for (Bilim.Item it : items) if (it.date.equals(d)) plan.lessons.add(toLesson(it));
        } else {
            for (Lesson l : lessons(c)) if (l.day == dayOf(target)) plan.lessons.add(l);
        }
        plan.title = offset == 0 ? "Сегодня" : offset == 1 ? "Завтра"
                : Character.toUpperCase(DAY_FULL[dayOf(target)].charAt(0)) + DAY_FULL[dayOf(target)].substring(1);
        plan.subtitle = offset <= 1 ? dateLabel(target)
                : target.get(Calendar.DAY_OF_MONTH) + " " + MONTH_GEN[target.get(Calendar.MONTH)];
        return plan;
    }

    public static String time(int minutes) {
        return String.format(Locale.ROOT, "%d:%02d", minutes / 60, minutes % 60);
    }

    public static String whenLabel(Next n) {
        if (n.next == null) return "";
        String day;
        if (n.nextOffsetDays == 0) day = "сегодня";
        else if (n.nextOffsetDays == 1) day = "завтра";
        else day = DAY_ACC[n.next.day];
        return day + " в " + time(n.next.start);
    }
}
