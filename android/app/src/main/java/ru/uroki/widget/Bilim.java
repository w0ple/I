package ru.uroki.widget;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Загрузка расписания и ДЗ из BilimClass.
 * API неофициальный (как в открытых проектах bilimclass-api / bilimclass-neo-bot),
 * поэтому разбор ответа сделан «терпимым» к разным названиям полей.
 */
public final class Bilim {

    private static final String API = "https://api.bilimclass.kz";
    private static final String PREFS = "bilim";
    private static final long STALE_MS = 60 * 60 * 1000L; // обновлять раз в час
    private static final Pattern TIME = Pattern.compile("(\\d{1,2}):(\\d{2})");
    private static final Pattern DATE_DMY = Pattern.compile("(\\d{2})\\.(\\d{2})\\.(\\d{4})");
    private static final Pattern DATE_YMD = Pattern.compile("(\\d{4})-(\\d{2})-(\\d{2})");

    /** Урок с конкретной датой. */
    public static final class Item {
        public final String date; // yyyy-MM-dd
        public final int start, end;
        public final String subject, homework;

        Item(String date, int start, int end, String subject, String homework) {
            this.date = date; this.start = start; this.end = end;
            this.subject = subject; this.homework = homework;
        }
    }

    private static SharedPreferences p(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static boolean isConnected(Context c) {
        return !p(c).getString("login", "").isEmpty();
    }

    public static String loginName(Context c) { return p(c).getString("login", ""); }
    public static long lastSync(Context c) { return p(c).getLong("synced", 0); }
    public static String lastError(Context c) { return p(c).getString("error", ""); }
    public static String lastRaw(Context c) { return p(c).getString("raw", ""); }

    public static boolean isStale(Context c) {
        return isConnected(c) && System.currentTimeMillis() - lastSync(c) > STALE_MS;
    }

    public static void logout(Context c) {
        p(c).edit().clear().apply();
    }

    // ---------- вход ----------

    /** Вход по логину и паролю BilimClass. Бросает исключение с понятным текстом. */
    public static void login(Context c, String login, String password) throws Exception {
        JSONObject body = new JSONObject();
        body.put("login", login.trim());
        body.put("password", password);
        Resp r = http("POST", API + "/api/v2/os/login", body.toString(), null, null);
        if (r.code == 401 || r.code == 403 || r.code == 422) {
            throw new Exception("Неверный логин или пароль (" + r.code + ")");
        }
        if (r.code >= 300) throw new Exception("BilimClass ответил ошибкой " + r.code + ": " + cut(r.body, 200));

        JSONObject o = new JSONObject(r.body);
        if (!o.has("access_token") && o.optJSONObject("data") != null) o = o.getJSONObject("data");
        String token = o.optString("access_token", "");
        if (token.isEmpty()) throw new Exception("Не нашёл токен в ответе: " + cut(r.body, 200));

        JSONObject ui = o.optJSONObject("user_info");
        if (ui == null) ui = new JSONObject();
        String school = firstNonEmpty(ui.optString("school_id", ""), ui.optString("schoolId", ""),
                ui.optJSONObject("school") != null ? ui.getJSONObject("school").optString("id", "") : "");
        String group = ui.optJSONObject("group") != null ? ui.getJSONObject("group").optString("id", "") : "";
        if (group.isEmpty()) group = ui.optString("group_id", ui.optString("groupId", ""));

        String year = "";
        JSONObject sch = ui.optJSONObject("school");
        JSONArray years = sch != null ? sch.optJSONArray("eduYears") : null;
        if (years != null) {
            for (int i = 0; i < years.length(); i++) {
                JSONObject y = years.optJSONObject(i);
                if (y != null && y.optBoolean("isCurrent", false)) year = y.optString("eduYear", "");
            }
        }
        if (year.isEmpty()) {
            Calendar now = Calendar.getInstance();
            int y = now.get(Calendar.YEAR);
            year = String.valueOf(now.get(Calendar.MONTH) >= Calendar.AUGUST ? y : y - 1);
        }

        p(c).edit()
                .putString("login", login.trim())
                .putString("pass", password)
                .putString("token", token)
                .putString("school", school)
                .putString("group", group)
                .putString("year", year)
                .apply();
    }

    private static void relogin(Context c) throws Exception {
        login(c, p(c).getString("login", ""), p(c).getString("pass", ""));
    }

    // ---------- загрузка ----------

    /** Загружает текущую и следующую неделю. Безопасно вызывать из фонового потока. */
    public static synchronized void sync(Context c) throws Exception {
        if (!isConnected(c)) return;
        try {
            if (p(c).getString("token", "").isEmpty()) relogin(c);
            Calendar monday = Calendar.getInstance();
            int dow = Data.dayOf(monday);
            monday.add(Calendar.DAY_OF_MONTH, 1 - dow);

            List<Item> all = new ArrayList<>();
            StringBuilder raw = new StringBuilder();
            for (int w = 0; w < 2; w++) {
                Calendar m = (Calendar) monday.clone();
                m.add(Calendar.DAY_OF_MONTH, 7 * w);
                String body = fetchWeek(c, m);
                if (w == 0) raw.append(cut(body, 20000));
                all.addAll(parseWeek(new JSONObject(body), m));
            }
            Collections.sort(all, (a, b) -> a.date.equals(b.date) ? a.start - b.start : a.date.compareTo(b.date));

            JSONArray arr = new JSONArray();
            for (Item it : all) {
                JSONObject o = new JSONObject();
                o.put("d", it.date); o.put("s", it.start); o.put("e", it.end);
                o.put("n", it.subject); o.put("h", it.homework);
                arr.put(o);
            }
            p(c).edit()
                    .putString("items", arr.toString())
                    .putString("raw", raw.toString())
                    .putLong("synced", System.currentTimeMillis())
                    .putString("error", all.isEmpty() ? "Уроков в ответе не нашёл" : "")
                    .apply();
        } catch (Exception e) {
            p(c).edit().putString("error", String.valueOf(e.getMessage())).apply();
            throw e;
        }
    }

    private static String fetchWeek(Context c, Calendar monday) throws Exception {
        for (int attempt = 0; attempt < 2; attempt++) {
            SharedPreferences sp = p(c);
            String school = sp.getString("school", "");
            String url = API + "/api/v4/os/clientoffice/diary"
                    + "?schoolId=" + enc(school)
                    + "&eduYear=" + enc(sp.getString("year", ""))
                    + "&date=" + enc(String.format(Locale.ROOT, "%02d.%02d.%04d",
                        monday.get(Calendar.DAY_OF_MONTH), monday.get(Calendar.MONTH) + 1,
                        monday.get(Calendar.YEAR)));
            String group = sp.getString("group", "");
            if (!group.isEmpty()) url += "&groupId=" + enc(group);

            Resp r = http("GET", url, null, sp.getString("token", ""), school);
            if ((r.code == 401 || r.code == 403) && attempt == 0) { relogin(c); continue; }
            if (r.code >= 300) throw new Exception("Дневник: ошибка " + r.code + ": " + cut(r.body, 200));
            return r.body;
        }
        throw new Exception("Не удалось войти заново");
    }

    // ---------- разбор ----------

    static List<Item> parseWeek(JSONObject resp, Calendar monday) {
        List<Item> out = new ArrayList<>();
        JSONObject data = resp.optJSONObject("data");
        if (data == null) data = resp;

        JSONArray days = data.optJSONArray("days");
        JSONArray rows = data.optJSONArray("rows");

        // Вариант 1: days[] — у каждого дня свой массив уроков.
        if (days != null) {
            for (int i = 0; i < days.length(); i++) {
                JSONObject day = days.optJSONObject(i);
                if (day == null) continue;
                JSONArray lessons = firstArray(day, "subjects", "lessons", "schedules", "items", "schedule");
                if (lessons == null) continue;
                String date = dateOf(day, monday, i);
                addLessons(out, date, lessons);
            }
        }
        // Вариант 2: rows[] — объекты { "dd.MM.yyyy": [уроки] }.
        if (out.isEmpty() && rows != null) {
            for (int i = 0; i < rows.length(); i++) {
                JSONObject row = rows.optJSONObject(i);
                if (row == null) continue;
                Iterator<String> keys = row.keys();
                while (keys.hasNext()) {
                    String k = keys.next();
                    String date = normDate(k);
                    JSONArray lessons = row.optJSONArray(k);
                    if (date != null && lessons != null) addLessons(out, date, lessons);
                }
            }
        }
        return out;
    }

    private static void addLessons(List<Item> out, String date, JSONArray lessons) {
        int fallback = 8 * 60;
        for (int j = 0; j < lessons.length(); j++) {
            JSONObject l = lessons.optJSONObject(j);
            if (l == null) continue;
            String subject = label(l, "subjectName", "label", "name", "title", "subject");
            if (subject.isEmpty()) continue;

            int start = -1, end = -1;
            String ts = firstNonEmpty(deepString(l, "timeStart"), deepString(l, "startTime"), deepString(l, "start"));
            String te = firstNonEmpty(deepString(l, "timeEnd"), deepString(l, "endTime"), deepString(l, "end"));
            start = minutes(ts); end = minutes(te);
            if (start < 0) {
                Object slot = l.opt("timeslot");
                if (slot == null) slot = l.opt("time");
                if (slot != null) {
                    Matcher m = TIME.matcher(slot.toString());
                    if (m.find()) start = Integer.parseInt(m.group(1)) * 60 + Integer.parseInt(m.group(2));
                    if (m.find()) end = Integer.parseInt(m.group(1)) * 60 + Integer.parseInt(m.group(2));
                }
            }
            if (start < 0) start = fallback;
            if (end <= start) end = start + 45;
            fallback = end + 10;

            String hw = homework(l);
            out.add(new Item(date, start, end, subject, hw));
        }
    }

    private static String homework(JSONObject l) {
        String hw = l.optString("homeworkBody", "");
        if (hw.isEmpty() || "null".equals(hw)) {
            Object h = l.opt("homework");
            if (h instanceof JSONObject) hw = label((JSONObject) h, "body", "text", "label", "description");
            else if (h instanceof String) hw = (String) h;
            else if (h instanceof JSONArray) {
                StringBuilder sb = new StringBuilder();
                JSONArray a = (JSONArray) h;
                for (int i = 0; i < a.length(); i++) {
                    Object x = a.opt(i);
                    String s = x instanceof JSONObject ? label((JSONObject) x, "body", "text", "label") : String.valueOf(x);
                    if (!s.isEmpty()) sb.append(sb.length() > 0 ? "; " : "").append(s);
                }
                hw = sb.toString();
            }
        }
        if (hw == null || "null".equals(hw)) hw = "";
        hw = hw.replaceAll("<[^>]+>", " ").replace("&nbsp;", " ").replaceAll("\\s+", " ").trim();
        if (hw.equalsIgnoreCase("не проставляется") || hw.equals("-")) hw = "";
        return hw;
    }

    private static String dateOf(JSONObject day, Calendar monday, int index) {
        for (String k : new String[]{"date", "day", "dayDate"}) {
            String d = normDate(day.optString(k, ""));
            if (d != null) return d;
        }
        int dayNum = day.optInt("dayOfWeek", day.optInt("weekDay", 0));
        int shift = dayNum >= 1 && dayNum <= 7 ? dayNum - 1 : index;
        Calendar c = (Calendar) monday.clone();
        c.add(Calendar.DAY_OF_MONTH, shift);
        return ymd(c);
    }

    static String normDate(String s) {
        if (s == null) return null;
        Matcher m = DATE_DMY.matcher(s);
        if (m.find()) return m.group(3) + "-" + m.group(2) + "-" + m.group(1);
        m = DATE_YMD.matcher(s);
        if (m.find()) return m.group(1) + "-" + m.group(2) + "-" + m.group(3);
        return null;
    }

    static String ymd(Calendar c) {
        return String.format(Locale.ROOT, "%04d-%02d-%02d",
                c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH));
    }

    private static int minutes(String s) {
        if (s == null || s.isEmpty()) return -1;
        Matcher m = TIME.matcher(s);
        return m.find() ? Integer.parseInt(m.group(1)) * 60 + Integer.parseInt(m.group(2)) : -1;
    }

    /** Строковое поле или поле .label/.name вложенного объекта. */
    private static String label(JSONObject o, String... keys) {
        for (String k : keys) {
            Object v = o.opt(k);
            if (v instanceof String && !((String) v).isEmpty() && !"null".equals(v)) return ((String) v).trim();
            if (v instanceof JSONObject) {
                JSONObject j = (JSONObject) v;
                for (String kk : new String[]{"label", "name", "nameRu", "title", "body"}) {
                    String s = j.optString(kk, "");
                    if (!s.isEmpty() && !"null".equals(s)) return s.trim();
                }
            }
        }
        return "";
    }

    /** Ищет строковое поле на этом уровне или на один уровень глубже (например time.timeStart). */
    private static String deepString(JSONObject o, String key) {
        String v = o.optString(key, "");
        if (!v.isEmpty() && !"null".equals(v) && !(o.opt(key) instanceof JSONObject)) return v;
        Iterator<String> it = o.keys();
        while (it.hasNext()) {
            Object x = o.opt(it.next());
            if (x instanceof JSONObject) {
                String s = ((JSONObject) x).optString(key, "");
                if (!s.isEmpty() && !"null".equals(s)) return s;
            }
        }
        return "";
    }

    private static JSONArray firstArray(JSONObject o, String... keys) {
        for (String k : keys) {
            JSONArray a = o.optJSONArray(k);
            if (a != null) return a;
        }
        return null;
    }

    // ---------- кэш ----------

    public static List<Item> cached(Context c) {
        List<Item> list = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(p(c).getString("items", "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                list.add(new Item(o.getString("d"), o.getInt("s"), o.getInt("e"),
                        o.getString("n"), o.optString("h", "")));
            }
        } catch (Exception ignored) { }
        return list;
    }

    // ---------- HTTP ----------

    private static final class Resp { int code; String body; }
    private static final String MATHRIX = UUID.randomUUID().toString();

    private static Resp http(String method, String url, String json, String token, String school) throws Exception {
        HttpURLConnection con = (HttpURLConnection) new URL(url).openConnection();
        con.setRequestMethod(method);
        con.setConnectTimeout(15000);
        con.setReadTimeout(20000);
        con.setRequestProperty("Accept", "application/json");
        con.setRequestProperty("X-Localization", "ru");
        con.setRequestProperty("X-Mathrix", MATHRIX);
        con.setRequestProperty("Origin", "https://www.bilimclass.kz");
        con.setRequestProperty("Referer", "https://www.bilimclass.kz/");
        con.setRequestProperty("User-Agent",
                "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36");
        if (token != null && !token.isEmpty()) con.setRequestProperty("Authorization", "Bearer " + token);
        if (school != null && !school.isEmpty()) con.setRequestProperty("x-school-id", school);
        if (json != null) {
            con.setDoOutput(true);
            con.setRequestProperty("Content-Type", "application/json");
            try (OutputStream os = con.getOutputStream()) {
                os.write(json.getBytes(StandardCharsets.UTF_8));
            }
        }
        Resp r = new Resp();
        r.code = con.getResponseCode();
        InputStream in = r.code >= 400 ? con.getErrorStream() : con.getInputStream();
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        if (in != null) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            in.close();
        }
        r.body = bo.toString("UTF-8");
        con.disconnect();
        return r;
    }

    private static String enc(String s) throws Exception { return URLEncoder.encode(s, "UTF-8"); }

    private static String cut(String s, int n) {
        if (s == null) return "";
        return s.length() > n ? s.substring(0, n) + "…" : s;
    }

    private static String firstNonEmpty(String... v) {
        for (String s : v) if (s != null && !s.isEmpty() && !"null".equals(s)) return s;
        return "";
    }
}
