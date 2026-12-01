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
        return !p(c).getString("token", "").isEmpty();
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

    /**
     * Вход через настоящую страницу BilimClass (WebView). Сюда приходят содержимое
     * localStorage сайта (JSON-объект ключ → строка) и cookies. Пароль приложение не видит.
     * Возвращает текст ошибки или null, если токен найден.
     */
    public static String saveFromWeb(Context c, String storageJson, String cookies) {
        try {
            JSONObject st = new JSONObject(storageJson);
            String token = "";
            Object direct = st.opt("token");
            if (direct instanceof String) token = unquote((String) direct);
            if (!looksLikeToken(token)) {
                token = "";
                Iterator<String> it = st.keys();
                while (it.hasNext() && token.isEmpty()) {
                    String k = it.next();
                    String v = unquote(st.optString(k, ""));
                    if (k.toLowerCase(Locale.ROOT).contains("token") && !k.toLowerCase(Locale.ROOT).contains("refresh")
                            && looksLikeToken(v)) token = v;
                }
            }
            if (token.isEmpty()) {
                // токен может лежать внутри JSON-состояния сайта
                Found f = new Found();
                Iterator<String> it = st.keys();
                while (it.hasNext()) walk(parseLoose(st.optString(it.next(), "")), f, 0);
                token = f.token;
            }
            if (token.startsWith("Bearer ")) token = token.substring(7);
            if (token.isEmpty()) return "нет токена";

            Found f = new Found();
            Iterator<String> it = st.keys();
            while (it.hasNext()) walk(parseLoose(st.optString(it.next(), "")), f, 0);

            String school = cookie(cookies, "schoolId");
            if (school.isEmpty()) school = f.school;
            String refresh = cookie(cookies, "r_t");
            String year = f.year;
            if (year.isEmpty()) {
                Calendar now = Calendar.getInstance();
                int y = now.get(Calendar.YEAR);
                year = String.valueOf(now.get(Calendar.MONTH) >= Calendar.AUGUST ? y : y - 1);
            }

            p(c).edit()
                    .putString("login", f.name.isEmpty() ? "аккаунт BilimClass" : f.name)
                    .putString("token", token)
                    .putString("refresh", refresh)
                    .putString("school", school)
                    .putString("group", f.group)
                    .putString("year", year)
                    .putString("storage", mask(storageJson) + "\n\ncookies: " + cookieNames(cookies))
                    .putLong("synced", 0)
                    .putString("error", "")
                    .apply();
            return null;
        } catch (Exception e) {
            return String.valueOf(e.getMessage());
        }
    }

    private static final class Found {
        String token = "", school = "", group = "", year = "", name = "";
    }

    private static Object parseLoose(String s) {
        s = s.trim();
        try {
            if (s.startsWith("{")) return new JSONObject(s);
            if (s.startsWith("[")) return new JSONArray(s);
        } catch (Exception ignored) { }
        return s;
    }

    /** Рекурсивно ищет в сохранённом состоянии сайта школу, класс, учебный год, имя. */
    private static void walk(Object o, Found f, int depth) {
        if (depth > 12 || o == null) return;
        if (o instanceof String) {
            String s = (String) o;
            if (s.startsWith("{") || s.startsWith("[")) walk(parseLoose(s), f, depth + 1);
            return;
        }
        if (o instanceof JSONArray) {
            JSONArray a = (JSONArray) o;
            for (int i = 0; i < a.length(); i++) walk(a.opt(i), f, depth + 1);
            return;
        }
        if (!(o instanceof JSONObject)) return;
        JSONObject j = (JSONObject) o;
        if (f.token.isEmpty() && looksLikeToken(j.optString("access_token", ""))) f.token = j.optString("access_token");
        if (f.token.isEmpty() && looksLikeToken(j.optString("token", ""))) f.token = j.optString("token");
        if (f.school.isEmpty()) f.school = scalar(j, "school_id", "schoolId");
        if (f.group.isEmpty()) {
            JSONObject g = j.optJSONObject("group");
            if (g != null) f.group = scalar(g, "id", "uuid");
            if (f.group.isEmpty()) f.group = scalar(j, "group_id", "groupId");
        }
        if (f.year.isEmpty() && j.optBoolean("isCurrent", false)) f.year = scalar(j, "eduYear");
        if (f.year.isEmpty() && j.has("eduYear") && !(j.opt("eduYear") instanceof JSONObject)) {
            String y = scalar(j, "eduYear");
            if (y.matches("\\d{4}")) f.year = y;
        }
        if (f.name.isEmpty()) {
            String fn = scalar(j, "firstName", "first_name");
            String ln = scalar(j, "lastName", "last_name");
            if (!fn.isEmpty()) f.name = (fn + " " + ln).trim();
        }
        Iterator<String> it = j.keys();
        while (it.hasNext()) walk(j.opt(it.next()), f, depth + 1);
    }

    private static String scalar(JSONObject j, String... keys) {
        for (String k : keys) {
            Object v = j.opt(k);
            if (v instanceof Number || (v instanceof String && !((String) v).isEmpty() && !"null".equals(v)))
                return String.valueOf(v);
        }
        return "";
    }

    private static boolean looksLikeToken(String s) {
        if (s == null) return false;
        if (s.startsWith("Bearer ")) s = s.substring(7);
        if (s.contains(" ")) return false;
        return (s.startsWith("eyJ") && s.split("\\.").length == 3) || s.length() >= 60;
    }

    private static String unquote(String s) {
        s = s.trim();
        if (s.length() >= 2 && s.startsWith("\"") && s.endsWith("\"")) s = s.substring(1, s.length() - 1);
        return s;
    }

    private static String cookie(String cookies, String name) {
        if (cookies == null) return "";
        for (String part : cookies.split(";")) {
            String[] kv = part.trim().split("=", 2);
            if (kv.length == 2 && kv[0].equals(name)) {
                try { return java.net.URLDecoder.decode(kv[1], "UTF-8"); } catch (Exception e) { return kv[1]; }
            }
        }
        return "";
    }

    private static String cookieNames(String cookies) {
        if (cookies == null) return "";
        StringBuilder sb = new StringBuilder();
        for (String part : cookies.split(";")) sb.append(part.trim().split("=", 2)[0]).append(" ");
        return sb.toString().trim();
    }

    /** Прячет токены, чтобы отладочный текст можно было безопасно переслать. */
    private static String mask(String s) {
        return cut(s.replaceAll("eyJ[A-Za-z0-9_\\-]+\\.[A-Za-z0-9_\\-]+\\.[A-Za-z0-9_\\-]*", "***")
                .replaceAll("[A-Za-z0-9_\\-]{60,}", "***"), 6000);
    }

    public static String storageDump(Context c) { return p(c).getString("storage", ""); }

    /** Продлить сессию по refresh-токену. */
    private static void refresh(Context c) throws Exception {
        String rt = p(c).getString("refresh", "");
        if (rt.isEmpty()) throw new Exception("Сессия истекла — войди в BilimClass заново");
        JSONObject body = new JSONObject();
        body.put("refreshToken", rt);
        Resp r = http("POST", API + "/api/v2/os/refresh_token", body.toString(), p(c).getString("token", ""), null);
        if (r.code >= 300) throw new Exception("Сессия истекла — войди в BilimClass заново (" + r.code + ")");
        JSONObject o = new JSONObject(r.body);
        if (!o.has("access_token") && o.optJSONObject("data") != null) o = o.getJSONObject("data");
        String t = o.optString("access_token", "");
        if (t.isEmpty()) throw new Exception("Сессия истекла — войди в BilimClass заново");
        p(c).edit().putString("token", t).putString("refresh", o.optString("refresh_token", rt)).apply();
    }

    // ---------- загрузка ----------

    /** Загружает текущую и следующую неделю. Безопасно вызывать из фонового потока. */
    public static synchronized void sync(Context c) throws Exception {
        if (!isConnected(c)) return;
        try {
            Calendar monday = Calendar.getInstance();
            int dow = Data.dayOf(monday);
            monday.add(Calendar.DAY_OF_MONTH, 1 - dow);

            List<Item> all = new ArrayList<>();
            StringBuilder raw = new StringBuilder();
            for (int w = 0; w < 2; w++) {
                Calendar m = (Calendar) monday.clone();
                m.add(Calendar.DAY_OF_MONTH, 7 * w);
                try {
                    String body = fetchWeek(c, m);
                    if (w == 0) raw.append(cut(body, 20000));
                    all.addAll(parseWeek(new JSONObject(body), m));
                } catch (Exception e) {
                    if (w == 0) throw e; // следующая неделя — не обязательно
                }
            }
            saveItems(c, all, raw.toString());
        } catch (Exception e) {
            p(c).edit().putString("error", String.valueOf(e.getMessage())).apply();
            throw e;
        }
    }

    private static String fetchWeek(Context c, Calendar monday) throws Exception {
        for (int attempt = 0; attempt < 2; attempt++) {
            SharedPreferences sp = p(c);
            String school = sp.getString("school", "");
            String url = sp.getString("diaryUrl", "");
            if (url.isEmpty()) {
                url = API + "/api/v4/os/clientoffice/diary"
                        + "?schoolId=" + enc(school)
                        + "&eduYear=" + enc(sp.getString("year", ""))
                        + "&date=" + enc(dmy(monday));
                String group = sp.getString("group", "");
                if (!group.isEmpty()) url += "&groupId=" + enc(group);
            } else {
                url = withDate(url, monday);
            }

            Resp r = http(c, "GET", url, null, sp.getString("token", ""), school);
            if (r.code == 401 && attempt == 0) { refresh(c); continue; }
            if (r.code >= 300) {
                throw new Exception("Сервер ответил " + r.code + " на запрос дневника.\n\n"
                        + cut(r.body, 1500) + "\n\nЗапрос: " + url.replaceAll("\\?.*", "")
                        + (sp.getString("diaryUrl", "").isEmpty()
                            ? "\n\nНажми «Открыть дневник на сайте» — приложение запомнит, как сайт получает расписание."
                            : ""));
            }
            return r.body;
        }
        throw new Exception("Сессия истекла — войди в BilimClass заново");
    }

    private static String dmy(Calendar c) {
        return String.format(Locale.ROOT, "%02d.%02d.%04d",
                c.get(Calendar.DAY_OF_MONTH), c.get(Calendar.MONTH) + 1, c.get(Calendar.YEAR));
    }

    private static final Pattern DATE_PARAM = Pattern.compile("([?&]date=)([^&]*)");

    /** Подставляет понедельник нужной недели в параметр date=, сохраняя формат даты сайта. */
    static String withDate(String url, Calendar monday) throws Exception {
        Matcher m = DATE_PARAM.matcher(url);
        if (!m.find()) return url + (url.contains("?") ? "&" : "?") + "date=" + enc(dmy(monday));
        String old = java.net.URLDecoder.decode(m.group(2), "UTF-8");
        String v = DATE_YMD.matcher(old).find() ? ymd(monday) : dmy(monday);
        return url.substring(0, m.start(2)) + enc(v) + url.substring(m.end(2));
    }

    private static Calendar mondayFromUrl(String url) {
        Calendar c = Calendar.getInstance();
        try {
            Matcher m = DATE_PARAM.matcher(url);
            if (m.find()) {
                String d = normDate(java.net.URLDecoder.decode(m.group(2), "UTF-8"));
                if (d != null) c.set(Integer.parseInt(d.substring(0, 4)), Integer.parseInt(d.substring(5, 7)) - 1,
                        Integer.parseInt(d.substring(8, 10)));
            }
        } catch (Exception ignored) { }
        c.add(Calendar.DAY_OF_MONTH, 1 - Data.dayOf(c));
        return c;
    }

    // ---------- перехват запросов сайта ----------

    /**
     * Вызывается из WebView, когда сам сайт BilimClass сделал запрос к своему API.
     * Запоминаем заголовки (токен и всё, что сайт требует) и, если это дневник, — сами уроки.
     * Возвращает true, если удалось получить расписание.
     */
    public static boolean onCaptured(Context c, String url, String headersJson, int status, String body) {
        SharedPreferences sp = p(c);
        String log = sp.getString("log", "");
        String line = status + " " + url.replaceAll("\\?.*", "");
        log = (line + "\n" + log);
        if (log.length() > 3000) log = log.substring(0, 3000);
        SharedPreferences.Editor ed = sp.edit().putString("log", log);

        if (status >= 200 && status < 300) {
            try {
                JSONObject h = new JSONObject(headersJson);
                JSONObject keep = new JSONObject();
                String token = "";
                Iterator<String> it = h.keys();
                while (it.hasNext()) {
                    String k = it.next();
                    String lk = k.toLowerCase(Locale.ROOT);
                    String v = h.optString(k);
                    if (lk.equals("authorization")) { token = v.replaceFirst("(?i)^bearer\\s+", ""); continue; }
                    if (lk.equals("content-type") || lk.equals("content-length")) continue;
                    keep.put(k, v);
                }
                if (keep.length() > 0) ed.putString("hdrs", keep.toString());
                if (looksLikeToken(token)) ed.putString("token", token);
                String school = "";
                for (String k : new String[]{"x-school-id", "X-School-Id", "X-SCHOOL-ID"})
                    if (school.isEmpty()) school = keep.optString(k, "");
                if (!school.isEmpty()) ed.putString("school", school);
            } catch (Exception ignored) { }
        }
        ed.apply();

        if (status < 200 || status >= 300 || body == null || !body.trim().startsWith("{")) return false;
        try {
            Calendar monday = mondayFromUrl(url);
            List<Item> items = parseWeek(new JSONObject(body), monday);
            if (items.isEmpty()) return false;
            if (sp.getString("token", "").isEmpty()) return false;
            String from = ymd(monday);
            Calendar sun = (Calendar) monday.clone();
            sun.add(Calendar.DAY_OF_MONTH, 6);
            String to = ymd(sun);
            List<Item> merged = new ArrayList<>();
            for (Item it : cached(c)) if (it.date.compareTo(from) < 0 || it.date.compareTo(to) > 0) merged.add(it);
            merged.addAll(items);
            saveItems(c, merged, cut(body, 20000));
            sp.edit().putString("diaryUrl", url).apply();
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    public static String requestLog(Context c) { return p(c).getString("log", ""); }
    public static boolean hasDiaryUrl(Context c) { return !p(c).getString("diaryUrl", "").isEmpty(); }

    private static void saveItems(Context c, List<Item> all, String raw) throws Exception {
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
                .putString("raw", raw)
                .putLong("synced", System.currentTimeMillis())
                .putString("error", all.isEmpty() ? "Уроков в ответе не нашёл" : "")
                .apply();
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
        return http(null, method, url, json, token, school);
    }

    private static Resp http(Context c, String method, String url, String json, String token, String school) throws Exception {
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
        if (c != null) {
            // те же заголовки, что отправляет сам сайт BilimClass
            try {
                JSONObject h = new JSONObject(p(c).getString("hdrs", "{}"));
                Iterator<String> it = h.keys();
                while (it.hasNext()) {
                    String k = it.next();
                    con.setRequestProperty(k, h.optString(k));
                }
            } catch (Exception ignored) { }
        }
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
