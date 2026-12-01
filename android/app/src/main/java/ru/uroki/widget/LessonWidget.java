package ru.uroki.widget;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.view.View;
import android.widget.RemoteViews;

import java.util.Calendar;

public class LessonWidget extends AppWidgetProvider {

    @Override
    public void onReceive(Context context, Intent intent) {
        super.onReceive(context, intent);
        String a = intent.getAction();
        if (a != null && !AppWidgetManager.ACTION_APPWIDGET_UPDATE.equals(a)) {
            updateAll(context); // смена времени, даты, перезагрузка
        }
    }

    @Override
    public void onUpdate(Context context, AppWidgetManager mgr, int[] ids) {
        render(context, mgr, ids);
        if (Bilim.isStale(context)) {
            // Тихо подтянуть свежие данные из BilimClass в фоне.
            final PendingResult pr = goAsync();
            final Context app = context.getApplicationContext();
            new Thread(() -> {
                try { Bilim.sync(app); } catch (Exception ignored) { }
                try { updateAll(app); } finally { pr.finish(); }
            }).start();
        }
    }

    @Override
    public void onDisabled(Context context) {
        AlarmManager am = context.getSystemService(AlarmManager.class);
        if (am != null) am.cancel(tick(context));
    }

    /** Перерисовать все виджеты (вызывается и из приложения после сохранения). */
    public static void updateAll(Context context) {
        AppWidgetManager mgr = AppWidgetManager.getInstance(context);
        int[] ids = mgr.getAppWidgetIds(new ComponentName(context, LessonWidget.class));
        render(context, mgr, ids);
    }

    private static void render(Context context, AppWidgetManager mgr, int[] ids) {
        Data.Next n = Data.findNextAuto(context, Calendar.getInstance());

        RemoteViews v = new RemoteViews(context.getPackageName(), R.layout.widget);
        if (n.next == null) {
            v.setTextViewText(R.id.label, "УРОКИ");
            v.setTextViewText(R.id.when, "");
            v.setTextViewText(R.id.subject, "Нет расписания");
            v.setTextViewText(R.id.hw, "Нажми, чтобы подключить BilimClass или заполнить расписание");
        } else {
            v.setTextViewText(R.id.label, "СЛЕДУЮЩИЙ УРОК");
            v.setTextViewText(R.id.when, Data.dayWord(n) + " · " + Data.time(n.next.start));
            v.setTextViewText(R.id.subject, n.next.subject);
            String hw = Data.homeworkOf(context, n.next);
            v.setTextViewText(R.id.hw, hw.isEmpty() ? "Не задано 🎉" : hw);
        }
        if (n.current != null) {
            v.setViewVisibility(R.id.nowRow, View.VISIBLE);
            v.setTextViewText(R.id.now,
                    "Сейчас " + n.current.subject + " · до " + Data.time(n.current.end));
        } else {
            v.setViewVisibility(R.id.nowRow, View.GONE);
        }

        Intent open = new Intent(context, MainActivity.class);
        v.setOnClickPendingIntent(R.id.root, PendingIntent.getActivity(context, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));

        for (int id : ids) mgr.updateAppWidget(id, v);

        // Запланировать следующее обновление на момент смены урока.
        if (ids.length > 0) {
            AlarmManager am = context.getSystemService(AlarmManager.class);
            if (am != null) am.setWindow(AlarmManager.RTC, n.nextChangeAt, 60_000, tick(context));
        }
    }

    private static PendingIntent tick(Context context) {
        Intent i = new Intent(context, LessonWidget.class);
        i.setAction(AppWidgetManager.ACTION_APPWIDGET_UPDATE);
        int[] ids = AppWidgetManager.getInstance(context)
                .getAppWidgetIds(new ComponentName(context, LessonWidget.class));
        i.putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids);
        return PendingIntent.getBroadcast(context, 1, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }
}
