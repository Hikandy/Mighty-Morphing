package app.mightymorphing.patches.joey

import app.mightymorphing.patches.shared.Constants.JOEY
import app.mightymorphing.patches.shared.indexOfReference
import app.mightymorphing.patches.shared.insertAt
import app.mightymorphing.patches.shared.returnBoolean
import app.mightymorphing.patches.shared.returnVoid
import app.mightymorphing.patches.shared.writeBody
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import com.android.tools.smali.dexlib2.Opcode

private const val CLEANUP = "Lapp/mightymorphing/extension/joey/BatteryCleanup;"

@Suppress("unused")
val batteryEfficiencyPatch = bytecodePatch(
    name = "Battery efficiency",
    description = "Stops background ad SDK initializers (AppLovin, Meta Audience Network, AdMob), Firebase/GMS analytics, DataTransport, Remote Config listeners/fetches, Crashlytics breadcrumb/key logging, per-request analytics regex matching, Play Billing reconnects and pause checks, PiracyChecker, and the defunct Gfycat SDK; tightens ExoPlayer feed video buffering (5 s min / 15 s max) and unbinds the :filedownloader process after downloads finish.",
) {
    compatibleWith(JOEY)

    extendWith("extensions/extension.mpe")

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

        // Silence Crashlytics key/breadcrumb background posts and leftover Activity pause billing checks.
        returnVoid(CrashlyticsKeyLogFingerprint.method)
        returnVoid(CrashlyticsDeviceInfoFingerprint.method)
        returnVoid(BillingPauseCheckFingerprint.method)

        // Cap ExoPlayer default feed video buffer (5 s min / 15 s max instead of 50 s / 50 s).
        writeBody(
            ExoLoadControlFingerprint.method,
            11,
            """
            new-instance v1, Lcom/google/android/exoplayer2/upstream/DefaultAllocator;
            const/4 v0, 0x1
            const/high16 v2, 0x10000
            invoke-direct {v1, v0, v2}, Lcom/google/android/exoplayer2/upstream/DefaultAllocator;-><init>(ZI)V
            const/16 v2, 0x1388
            const/16 v3, 0x3a98
            const/16 v4, 0x5dc
            const/16 v5, 0x9c4
            const/4 v6, -0x1
            const/4 v7, 0x0
            const/4 v8, 0x0
            const/4 v9, 0x0
            move-object v0, p0
            invoke-direct/range {v0 .. v9}, Lcom/google/android/exoplayer2/DefaultLoadControl;-><init>(Lcom/google/android/exoplayer2/upstream/DefaultAllocator;IIIIIZIZ)V
            return-void
            """,
        )

        // Unbind FileDownloader's :filedownloader service once DownloadService finishes idle waiting.
        DownloadServiceIdleStopFingerprint.method.apply {
            val stopIndex = indexOfReference("Landroid/app/Service;->stopSelf()V")
            insertAt(
                stopIndex,
                """
                invoke-static {}, $CLEANUP->releaseFileDownloader()V
                """,
            )
        }
    }
}
