package com.sproutmemo.android.appupdate

import android.content.Context
import com.sproutmemo.android.data.remote.ApiClient

/**
 * 轻量单例持有器（无 Hilt），管理全局唯一的 [AppUpdateManager] 实例。
 */
object SproutAppUpdateHolder {

    @Volatile
    private var manager: AppUpdateManager? = null

    fun init(context: Context): AppUpdateManager = getManager(context)

    fun getManager(context: Context): AppUpdateManager {
        return manager ?: synchronized(this) {
            val appCtx = context.applicationContext
            manager ?: AppUpdateManager(
                context = appCtx,
                tokenManager = ApiClient.getTokenManager(appCtx)
            ).also { manager = it }
        }
    }
}

