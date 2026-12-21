package com.example.pickup

import android.app.Application
import com.example.pickup.widget.WidgetRefresher
import com.example.pickup.work.CleanupWorker

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        CleanupWorker.schedule(this)
        // 进程启动时顺带刷新组件并重排时间边界闹钟（强制停止会清空闹钟，重新打开 App 后自愈）
        WidgetRefresher.refresh(this)
    }
}
