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
import app.morphe.patcher.patch.resourcePatch
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.smali.ExternalLabel
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import org.w3c.dom.Element

private const val CLEANUP = "Lapp/mightymorphing/extension/joey/BatteryCleanup;"

private val DISABLED_MANIFEST_METADATA = listOf(
    "firebase_crashlytics_collection_enabled",
    "firebase_analytics_collection_enabled",
)

private val DISABLED_MANIFEST_SERVICES = setOf(
    "com.google.android.gms.measurement.AppMeasurementService",
    "com.google.android.gms.measurement.AppMeasurementJobService",
    "com.google.android.datatransport.runtime.scheduling.jobscheduling.JobInfoSchedulerService",
    "com.google.android.gms.ads.AdService",
)

private val DISABLED_MANIFEST_RECEIVERS = setOf(
    "com.google.android.gms.measurement.AppMeasurementReceiver",
    "com.google.android.datatransport.runtime.scheduling.jobscheduling.AlarmManagerSchedulerBroadcastReceiver",
)

private val batteryEfficiencyManifestPatch = resourcePatch {
    compatibleWith(JOEY)

    execute {
        document("AndroidManifest.xml").use { manifest ->
            val applications = manifest.getElementsByTagName("application")
            if (applications.length == 0) {
                error("application element was not found in AndroidManifest.xml")
            }
            val application = applications.item(0) as Element

            val metaNodes = application.getElementsByTagName("meta-data")
            val existingMeta = mutableMapOf<String, Element>()
            for (i in 0 until metaNodes.length) {
                val node = metaNodes.item(i) as Element
                if (node.parentNode !== application) continue
                existingMeta[node.getAttribute("android:name")] = node
            }
            for (metaName in DISABLED_MANIFEST_METADATA) {
                val existing = existingMeta[metaName]
                if (existing != null) {
                    existing.setAttribute("android:value", "false")
                } else {
                    val el = manifest.createElement("meta-data")
                    el.setAttribute("android:name", metaName)
                    el.setAttribute("android:value", "false")
                    application.appendChild(el)
                }
            }

            fun disableComponents(tagName: String, targets: Set<String>) {
                val nodes = application.getElementsByTagName(tagName)
                for (i in 0 until nodes.length) {
                    val node = nodes.item(i) as Element
                    if (node.getAttribute("android:name") in targets) {
                        node.setAttribute("android:enabled", "false")
                    }
                }
            }

            disableComponents("service", DISABLED_MANIFEST_SERVICES)
            disableComponents("receiver", DISABLED_MANIFEST_RECEIVERS)
        }
    }
}

private fun MutableMethod.requireBatteryNotLowConstraint() {
    val buildIndex = indexOfReference("Lg1/b\$a;->a()Lg1/b;")
    val buildInstruction = instructions[buildIndex] as? FiveRegisterInstruction
        ?: throw PatchException("$definingClass->$name has unexpected Constraints.Builder.build() instruction")
    val builderReg = buildInstruction.registerC
    if (builderReg > 15) {
        throw PatchException("$definingClass->$name Constraints.Builder register v$builderReg is out of range")
    }
    insertAt(
        buildIndex,
        """
        invoke-static {v$builderReg}, $CLEANUP->requireBatteryNotLow(Ljava/lang/Object;)V
        """,
    )
}

@Suppress("unused")
val batteryEfficiencyPatch = bytecodePatch(
    name = "Battery efficiency",
    description = "Stops background ad SDK initializers (AppLovin, Meta Audience Network, AdMob), Firebase/GMS analytics, DataTransport job scheduling, Crashlytics data collection and breadcrumb/key logging, Remote Config listeners/fetches, per-request analytics regex matching, Play Billing reconnects and pause checks, PiracyChecker, and the defunct Gfycat SDK; enforces battery-not-low constraints on Mail/Track WorkManager polling and skips Track polling when no posts are tracked; tightens ExoPlayer feed video buffering (5 s min / 15 s max), pauses/releases feed video immediately on screen-off or background, and unbinds the :filedownloader process after downloads finish.",
) {
    compatibleWith(JOEY)
    dependsOn(batteryEfficiencyManifestPatch)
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

        // Analytics, AppMeasurement wake locks/jobs, DataTransport scheduling/wakeups, and per-API regex matching.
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
        returnVoid(DataTransportJobScheduleFingerprint.method)
        returnBoolean(DataTransportJobFingerprint.method, false)
        returnVoid(DataTransportAlarmFingerprint.method)

        // Disable FirebaseCrashlytics data collection at the arbiter regardless of persisted prefs.
        returnBoolean(CrashlyticsDataCollectionEnabledFingerprint.method, false)
        returnVoid(CrashlyticsSetDataCollectionFingerprint.method)
        returnVoid(CrashlyticsGrantDataCollectionFingerprint.method)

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

        // Enforce requiresBatteryNotLow on Mail/Track WorkManager requests and skip Track scheduling with 0 posts.
        BootMailScheduleFingerprint.method.requireBatteryNotLowConstraint()
        MailNotificationScheduleFingerprint.method.requireBatteryNotLowConstraint()

        BootTrackScheduleFingerprint.method.apply {
            requireBatteryNotLowConstraint()
            insertAt(
                0,
                """
                invoke-static {}, $CLEANUP->hasTrackedPosts()Z
                move-result v0
                if-nez v0, :morphe_track_boot_proceed
                invoke-static {}, Ldb/c;->b()Ldb/c;
                move-result-object v0
                invoke-virtual {v0}, Ldb/c;->a()V
                return-void
                """,
                ExternalLabel("morphe_track_boot_proceed", instructions[0]),
            )
        }

        TrackNotificationScheduleFingerprint.method.apply {
            requireBatteryNotLowConstraint()
            insertAt(
                0,
                """
                invoke-static {}, $CLEANUP->hasTrackedPosts()Z
                move-result v0
                if-nez v0, :morphe_track_sched_proceed
                invoke-virtual {p0}, Ldb/c;->a()V
                return-void
                """,
                ExternalLabel("morphe_track_sched_proceed", instructions[0]),
            )
        }

        TrackedPostsAddFingerprint.method.apply {
            val saveIndex = indexOfReference("Lk9/a;->l(Ljava/util/List;)V")
            insertAt(
                saveIndex + 1,
                """
                invoke-static {}, Ldb/c;->b()Ldb/c;
                move-result-object v0
                invoke-virtual {v0}, Ldb/c;->e()V
                """,
            )
        }

        TrackedPostsRemoveFingerprint.method.apply {
            val saveIndex = indexOfReference("Lk9/a;->l(Ljava/util/List;)V")
            insertAt(
                saveIndex + 1,
                """
                invoke-static {}, $CLEANUP->cancelTrackWorkerIfEmpty()V
                """,
            )
        }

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

        // Pause/release active feed ExoPlayer instances immediately on HomeActivity pause/stop or screen lock,
        // and defer any late async playback starts while HomeActivity is backgrounded or screen-off.
        HomeActivityPauseFingerprint.method.insertAt(
            0,
            """
            invoke-static {p0}, $CLEANUP->onHomePaused(Landroid/app/Activity;)V
            """,
        )

        HomeActivityStopFingerprint.method.insertAt(
            0,
            """
            invoke-static {p0}, $CLEANUP->onHomeStopped(Landroid/app/Activity;)V
            """,
        )

        HomeActivityResumeFingerprint.method.insertAt(
            0,
            """
            invoke-static {p0}, $CLEANUP->onHomeResumed(Landroid/app/Activity;)V
            """,
        )

        BaseActivityWindowFocusFingerprint.method.insertAt(
            0,
            """
            invoke-static {p0, p1}, $CLEANUP->onWindowFocusChanged(Landroid/app/Activity;Z)V
            """,
        )

        ExoPrepareMediaFingerprint.method.insertAt(
            0,
            """
            invoke-static {p0, p3}, $CLEANUP->shouldStartFeedPlayer(Ljava/lang/Object;Z)Z
            move-result p3
            """,
        )

        ExoResumePlaybackFingerprint.method.apply {
            insertAt(
                0,
                """
                invoke-static {p0}, $CLEANUP->shouldResumeFeedPlayer(Ljava/lang/Object;)Z
                move-result v0
                if-nez v0, :morphe_exo_resume_ok
                return-void
                """,
                ExternalLabel("morphe_exo_resume_ok", instructions[0]),
            )
        }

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
