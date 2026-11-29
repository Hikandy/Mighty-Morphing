package app.mightymorphing.patches.joey

import app.mightymorphing.patches.shared.Constants.JOEY
import app.mightymorphing.patches.shared.indexOfReference
import app.mightymorphing.patches.shared.returnBoolean
import app.mightymorphing.patches.shared.returnVoid
import app.mightymorphing.patches.shared.writeBody
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import com.android.tools.smali.dexlib2.Opcode

@Suppress("unused")
val batteryEfficiencyPatch = bytecodePatch(
    name = "Battery efficiency",
    description = "Stops background ad SDK initializers (AppLovin, Meta Audience Network, AdMob), Firebase/GMS analytics, DataTransport, and Remote Config listeners/fetches, per-request analytics regex matching, Play Billing reconnects, PiracyChecker, and the defunct Gfycat SDK.",
) {
    compatibleWith(JOEY)

    execute {
        // Residual Ad SDK startup initializers (keep ContentProvider.attachInfo intact where required).
        returnBoolean(AppLovinInitFingerprint.method, true)
        returnBoolean(FacebookAdsInitFingerprint.method, false)
        writeBody(
            MobileAdsInitProviderFingerprint.method,
            3,
            """
            invoke-super {p0, p1, p2}, Landroid/content/ContentProvider;->attachInfo(Landroid/content/Context;Landroid/content/pm/ProviderInfo;)V
            return-void
            """,
        )
        returnVoid(MobileAdsAppInitFingerprint.method)

        // Analytics, AppMeasurement wake locks/jobs, DataTransport wakeups, and per-API regex matching.
        returnVoid(FirebaseAnalyticsInitFingerprint.method)
        returnBoolean(AnalyticsPrefFingerprint.method, false)
        returnVoid(AnalyticsEventFingerprint.method)
        returnVoid(AnalyticsApiMatchFingerprint.method)
        returnVoid(AnalyticsDailyReportFingerprint.method)
        returnVoid(FirebaseLogEventFingerprint.method)
        returnVoid(FirebaseScreenTrackFingerprint.method)
        returnVoid(AppMeasurementReceiverFingerprint.method)
        returnBoolean(AppMeasurementJobFingerprint.method, false)
        writeBody(
            AppMeasurementServiceFingerprint.method,
            5,
            """
            invoke-virtual {p0, p3}, Landroid/app/Service;->stopSelfResult(I)Z
            const/4 v0, 0x2
            return v0
            """,
        )
        returnBoolean(DataTransportJobFingerprint.method, false)
        returnVoid(DataTransportAlarmFingerprint.method)

        // Residual Play licensing, Play Billing IPC reconnects, and defunct Gfycat SDK.
        returnVoid(PiracyCheckFingerprint.method)
        returnVoid(BillingConnectFingerprint.method)
        returnVoid(BillingResumeFingerprint.method)
        returnVoid(GfycatInitFingerprint.method)

        // Keep bundled Remote Config defaults; stop the realtime config stream and background fetches.
        RemoteConfigInitFingerprint.method.apply {
            val listenerCallIndex = indexOfReference(
                "Lcom/google/firebase/remoteconfig/FirebaseRemoteConfig;->g(",
            )
            if (listenerCallIndex + 1 < instructions.size &&
                instructions[listenerCallIndex + 1].opcode == Opcode.MOVE_RESULT_OBJECT
            ) {
                throw PatchException("${definingClass}->$name has unexpected move-result after g()")
            }
            replaceInstruction(listenerCallIndex, "nop")
        }
        returnVoid(RemoteConfigFetchFingerprint.method)
    }
}
