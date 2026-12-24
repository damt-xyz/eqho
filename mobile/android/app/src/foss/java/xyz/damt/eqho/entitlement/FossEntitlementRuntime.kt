package xyz.damt.eqho.entitlement

import android.content.Context

/**
 * Pure-FOSS runtime holder for F-Droid and open-source builds.
 * Contains zero Google Play Billing dependencies and unlocks unlimited offline dictation for free.
 */
object EqhoEntitlementRuntime {
    @Volatile
    private var quotaStoreInstance: WeeklyQuotaStore? = null

    @Volatile
    private var entitlementInstance: EntitlementProvider? = null

    fun quotaStore(context: Context): WeeklyQuotaStore {
        return quotaStoreInstance ?: synchronized(this) {
            quotaStoreInstance ?: WeeklyQuotaStore(context.applicationContext).also {
                quotaStoreInstance = it
            }
        }
    }

    fun entitlementProvider(context: Context): EntitlementProvider {
        return entitlementInstance ?: synchronized(this) {
            entitlementInstance ?: FreeEditionEntitlementProvider(initialPro = true).also {
                entitlementInstance = it
            }
        }
    }
}
