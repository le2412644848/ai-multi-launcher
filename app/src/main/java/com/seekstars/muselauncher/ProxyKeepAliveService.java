package com.seekstars.muselauncher;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

/**
 * 有账号走代理时的前台服务：让 App 进程（以及其中的 mihomo 子进程、后台 WebView）
 * 退到后台后不被系统冻结或回收，后台生成、群聊任务和代理出口才能持续工作。
 * 被系统杀掉也不自动拉起：回到前台时 MainActivity 会重新同步并启动核心。
 */
public class ProxyKeepAliveService extends Service {

    private static final String CHANNEL_ID = "proxy_core";
    private static final int NOTIFICATION_ID = 0x4d4c;
    private static final String EXTRA_COUNT = "proxied_count";

    /** wanted=true 时启动/刷新通知（proxiedCount 为走代理的账号数），false 时停止。 */
    static void sync(Context ctx, boolean wanted, int proxiedCount) {
        Context app = ctx.getApplicationContext();
        Intent intent = new Intent(app, ProxyKeepAliveService.class);
        if (!wanted) {
            app.stopService(intent);
            return;
        }
        intent.putExtra(EXTRA_COUNT, proxiedCount);
        try {
            app.startForegroundService(intent);
        } catch (Exception ignored) {
            // 后台启动受限（ForegroundServiceStartNotAllowedException）时放弃保活，不影响代理本身
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        int count = intent != null ? intent.getIntExtra(EXTRA_COUNT, 0) : 0;
        Notification n = buildNotification(count);
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            } else {
                startForeground(NOTIFICATION_ID, n);
            }
        } catch (Exception e) {
            stopSelf();
        }
        return START_NOT_STICKY;
    }

    private Notification buildNotification(int count) {
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm != null && nm.getNotificationChannel(CHANNEL_ID) == null) {
            NotificationChannel ch = new NotificationChannel(CHANNEL_ID,
                    getString(R.string.keepalive_channel_name), NotificationManager.IMPORTANCE_LOW);
            ch.setShowBadge(false);
            nm.createNotificationChannel(ch);
        }
        Intent open = new Intent(this, MainActivity.class)
                .setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_shield)
                .setContentTitle(getString(R.string.keepalive_title))
                .setContentText(getString(R.string.keepalive_text_fmt, count))
                .setContentIntent(pi)
                .setOngoing(true)
                .setShowWhen(false)
                .build();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
