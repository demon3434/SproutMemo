package com.sproutmemo.android.data.local

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.first

internal object TokenManagerMigration {
    suspend fun migrateLegacyIfNeeded(
        deviceStore: DataStore<Preferences>,
        sessionStore: DataStore<Preferences>,
        legacyStore: DataStore<Preferences>?,
        currentVersion: Int,
        keyIntranetUrl: Preferences.Key<String>,
        keyExtranetUrl: Preferences.Key<String>,
        keyActiveServerUrl: Preferences.Key<String>,
        keySttEnabled: Preferences.Key<Boolean>,
        keySelectedSttEngine: Preferences.Key<String>,
        keyMigrationVersion: Preferences.Key<Int>,
        keyAccessToken: Preferences.Key<String>,
        keyRefreshToken: Preferences.Key<String>,
        keyUserId: Preferences.Key<String>,
        keyUserRole: Preferences.Key<String>,
        keyUserName: Preferences.Key<String>,
        keyUserNickname: Preferences.Key<String>,
        keyBoundStudentsJson: Preferences.Key<String>,
        keyThemeId: Preferences.Key<Int>,
        keyVideoQuality: Preferences.Key<String>,
        keyCachedAnchorUserId: Preferences.Key<String>,
        keyCachedAnchorUsername: Preferences.Key<String>
    ) {
        val currentVer = deviceStore.data.first()[keyMigrationVersion] ?: 0
        if (currentVer >= currentVersion) return

        val legacy = legacyStore?.data?.first()
        if (legacy != null && legacy.asMap().isNotEmpty()) {
            val intra = legacy[keyIntranetUrl] ?: ""
            val extra = legacy[keyExtranetUrl] ?: ""
            val active = legacy[keyActiveServerUrl] ?: intra
            val sttEnabled = legacy[keySttEnabled]
            val sttEngine = legacy[keySelectedSttEngine]

            deviceStore.edit { prefs ->
                if (prefs[keyIntranetUrl].isNullOrBlank() && intra.isNotBlank()) prefs[keyIntranetUrl] = intra
                if (prefs[keyExtranetUrl].isNullOrBlank() && extra.isNotBlank()) prefs[keyExtranetUrl] = extra
                if (prefs[keyActiveServerUrl].isNullOrBlank() && active.isNotBlank()) prefs[keyActiveServerUrl] = active
                if (sttEnabled != null && !prefs.contains(keySttEnabled)) prefs[keySttEnabled] = sttEnabled
                if (!sttEngine.isNullOrBlank() && prefs[keySelectedSttEngine].isNullOrBlank()) {
                    prefs[keySelectedSttEngine] = sttEngine
                }
                prefs[keyMigrationVersion] = currentVersion
            }

            val acc = legacy[keyAccessToken]
            val ref = legacy[keyRefreshToken]
            val uid = legacy[keyUserId]
            val role = legacy[keyUserRole]
            val uname = legacy[keyUserName]
            val nick = legacy[keyUserNickname]
            val bound = legacy[keyBoundStudentsJson]
            val theme = legacy[keyThemeId]
            val vq = legacy[keyVideoQuality]

            sessionStore.edit { prefs ->
                if (!acc.isNullOrBlank() && prefs[keyAccessToken].isNullOrBlank()) prefs[keyAccessToken] = acc
                if (!ref.isNullOrBlank() && prefs[keyRefreshToken].isNullOrBlank()) prefs[keyRefreshToken] = ref
                if (!uid.isNullOrBlank() && prefs[keyUserId].isNullOrBlank()) prefs[keyUserId] = uid
                if (!role.isNullOrBlank() && prefs[keyUserRole].isNullOrBlank()) prefs[keyUserRole] = role
                if (!uname.isNullOrBlank() && prefs[keyUserName].isNullOrBlank()) prefs[keyUserName] = uname
                if (!nick.isNullOrBlank() && prefs[keyUserNickname].isNullOrBlank()) prefs[keyUserNickname] = nick
                if (!bound.isNullOrBlank() && prefs[keyBoundStudentsJson].isNullOrBlank()) prefs[keyBoundStudentsJson] = bound
                if (theme != null && !prefs.contains(keyThemeId)) prefs[keyThemeId] = theme
                if (!vq.isNullOrBlank() && prefs[keyVideoQuality].isNullOrBlank()) prefs[keyVideoQuality] = vq
                if (!uid.isNullOrBlank() && prefs[keyCachedAnchorUserId].isNullOrBlank()) prefs[keyCachedAnchorUserId] = uid
                if (!uname.isNullOrBlank() && prefs[keyCachedAnchorUsername].isNullOrBlank()) prefs[keyCachedAnchorUsername] = uname
            }

            legacyStore.edit { it.clear() }
        } else {
            deviceStore.edit { prefs ->
                TokenManager.assertDeviceKeyAllowed(keyMigrationVersion.name)
                prefs[keyMigrationVersion] = currentVersion
            }
        }
    }
}

