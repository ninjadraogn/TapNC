package com.example.firebase

import android.content.Context
import com.example.diagnostics.DebugLogStore
import com.example.diagnostics.LogCategory
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.auth

/**
 * Safe wrappers around Firebase & Google Play Services so TapNC runs reliably
 * on de-Googled Android devices (GrapheneOS, LineageOS, Huawei, microG) and
 * open-source builds without google-services.json.
 */
object FirebaseAvailability {

    fun isFirebaseConfigured(context: Context): Boolean {
        return try {
            val apps = FirebaseApp.getApps(context.applicationContext)
            if (apps.isNotEmpty()) return true
            FirebaseApp.initializeApp(context.applicationContext) != null
        } catch (_: Throwable) {
            false
        }
    }

    fun currentUserOrNull(): FirebaseUser? {
        return try {
            if (FirebaseApp.getApps(FirebaseApp.getInstance().applicationContext).isEmpty()) {
                return null
            }
            Firebase.auth.currentUser
        } catch (_: Throwable) {
            null
        }
    }

    fun addAuthStateListenerSafe(listener: FirebaseAuth.AuthStateListener): (() -> Unit)? {
        return try {
            val auth = Firebase.auth
            auth.addAuthStateListener(listener)
            val unregister: () -> Unit = {
                try {
                    auth.removeAuthStateListener(listener)
                } catch (_: Throwable) {
                }
            }
            unregister
        } catch (t: Throwable) {
            DebugLogStore.d(
                LogCategory.AUTH,
                "Firebase Auth unavailable on this build/device; Local Mode ready",
                t.message
            )
            null
        }
    }

    fun signOutSafe() {
        try {
            Firebase.auth.signOut()
        } catch (_: Throwable) {
        }
    }
}
