package app.mightymorphing.patches.joey

import app.mightymorphing.patches.shared.Constants.JOEY
import app.mightymorphing.patches.shared.indexOfReference
import app.mightymorphing.patches.shared.insertAt
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.patch.resourcePatch
import app.morphe.patcher.util.smali.ExternalLabel
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import org.w3c.dom.Element

private const val EXTENSION = "Lapp/mightymorphing/extension/joey/YouTubePlayer;"
private const val SETTINGS = "Lapp/mightymorphing/extension/joey/MorpheSettings;"

private val POT_PACKAGES = listOf(
    "app.morphe.pot.helper",
    "app.morphe.android.gms",
    "com.mgoogle.android.gms",
)

private val youtubePlayerManifestPatch = resourcePatch {
    compatibleWith(JOEY)

    execute {
        document("AndroidManifest.xml").use { manifest ->
            val root = manifest.documentElement
            val existingQueries = root.getElementsByTagName("queries")
            val queries = if (existingQueries.length > 0) {
                existingQueries.item(0) as Element
            } else {
                manifest.createElement("queries").also { root.appendChild(it) }
            }

            val existingPackages = mutableSetOf<String>()
            val pkgNodes = queries.getElementsByTagName("package")
            for (i in 0 until pkgNodes.length) {
                val node = pkgNodes.item(i) as Element
                existingPackages.add(node.getAttribute("android:name"))
            }

            for (pkg in POT_PACKAGES) {
                if (pkg in existingPackages) continue
                val el = manifest.createElement("package")
                el.setAttribute("android:name", pkg)
                queries.appendChild(el)
            }
        }
    }
}

@Suppress("unused")
val youtubePlayerPatch = bytecodePatch(
    name = "YouTube native player",
    description = "Plays YouTube links from posts and comments in Joey's native ExoPlayer viewer with optional inline feed autoplay (400 ms settle debounce), hold-to-preview (Media Peek), timestamp auto-seek, configurable quality (default 720p), optional PotHelper PoToken support, and native downloads (with audio) from the viewer and post download icons. Extra settings in Joey Settings - Morphe Settings.",
) {
    compatibleWith(JOEY)
    dependsOn(youtubePlayerManifestPatch)
    extendWith("extensions/extension.mpe")

    execute {
        val openContent = OpenContentFingerprint.method
        openContent.insertAt(
            0,
            """
            invoke-static {p0, p1}, $EXTENSION->intercept(Landroid/content/Context;Ljava/lang/String;)Z
            move-result v0
            if-eqz v0, :morphe_yt_intercept_skip
            return-void
            """,
            ExternalLabel("morphe_yt_intercept_skip", openContent.instructions[0]),
        )

        val openYtActivity = OpenYouTubeActivityFingerprint.method
        openYtActivity.insertAt(
            0,
            """
            invoke-static {p0, p1}, $EXTENSION->interceptYtActivity(Landroid/content/Context;Ljava/lang/String;)Z
            move-result v0
            if-eqz v0, :morphe_yt_activity_skip
            return-void
            """,
            ExternalLabel("morphe_yt_activity_skip", openYtActivity.instructions[0]),
        )

        // id.a.l has registers=5, ins=5 (no v* locals). p1 is already stored in id.a.g at 0000
        // and overwritten immediately at the switch table lookup, so it is safe to reuse here.
        val resolver = MediaResolverLoadFingerprint.method
        val switchIndex = resolver.indexOfReference("Lid/a\$f;->a:[I")
        resolver.insertAt(
            switchIndex,
            """
            iget-object p1, p0, Lid/a;->i:Ljava/lang/String;
            invoke-static {p0, p1}, $EXTENSION->resolveInViewer(Ljava/lang/Object;Ljava/lang/String;)Z
            move-result p1
            if-eqz p1, :morphe_yt_resolve_skip
            return-void
            """,
            ExternalLabel("morphe_yt_resolve_skip", resolver.instructions[switchIndex]),
        )

        val buildSource = ExoBuildMediaSourceFingerprint.method
        buildSource.insertAt(
            0,
            """
            invoke-static {p0, p1}, $EXTENSION->buildMediaSource(Ljava/lang/Object;Landroid/net/Uri;)Ljava/lang/Object;
            move-result-object v0
            if-eqz v0, :morphe_yt_media_skip
            check-cast v0, Lcom/google/android/exoplayer2/source/MediaSource;
            return-object v0
            """,
            ExternalLabel("morphe_yt_media_skip", buildSource.instructions[0]),
        )

        val feedPlay = FeedVideoPlayFingerprint.method
        val feedCheckIndex = feedPlay.indexOfReference("Lx8/f0;->F()Z")
        feedPlay.insertAt(
            feedCheckIndex,
            """
            invoke-static {p0}, $EXTENSION->startFeedAutoplay(Ljava/lang/Object;)Z
            move-result v0
            if-eqz v0, :morphe_yt_feed_skip
            return-void
            """,
            ExternalLabel("morphe_yt_feed_skip", feedPlay.instructions[feedCheckIndex]),
        )

        FeedVideoPauseFingerprint.method.insertAt(
            0,
            """
            invoke-static {p0}, $EXTENSION->cancelFeedAutoplay(Ljava/lang/Object;)V
            """,
        )

        FeedVideoResetFingerprint.method.insertAt(
            0,
            """
            invoke-static {p0}, $EXTENSION->cancelFeedAutoplay(Ljava/lang/Object;)V
            """,
        )

        val downloadStart = DownloadStartFingerprint.method
        downloadStart.insertAt(
            0,
            """
            iget-object v0, p0, Lo/o/joey/Activities/BaseActivity;->O:Ljava/lang/String;
            invoke-static {p0, v0}, $EXTENSION->downloadIfYouTube(Landroid/app/Activity;Ljava/lang/String;)Z
            move-result v0
            if-eqz v0, :morphe_yt_dl_skip
            return-void
            """,
            ExternalLabel("morphe_yt_dl_skip", downloadStart.instructions[0]),
        )

        val peek = PeekActionFingerprint.method
        val unescapeIdx = peek.indexOfReference("Lye/i;->a(Ljava/lang/String;)Ljava/lang/String;")
        val moveInsn = peek.instructions.getOrNull(unescapeIdx + 1)
        if (moveInsn == null || moveInsn.opcode != Opcode.MOVE_RESULT_OBJECT) {
            throw PatchException("Lxd/a;->b missing move-result-object after ye.i.a")
        }
        val urlReg = (moveInsn as OneRegisterInstruction).registerA
        peek.insertAt(
            unescapeIdx + 2,
            """
            invoke-static {v$urlReg, p1}, $EXTENSION->resolvePeekUrl(Ljava/lang/String;Landroid/view/View;)Ljava/lang/String;
            move-result-object v$urlReg
            """,
        )

        SettingsHookFingerprint.method.insertAt(
            0,
            """
            invoke-static {}, $SETTINGS->enableYouTubePlayer()V
            invoke-static {p0}, $SETTINGS->attach(Landroid/app/Activity;)V
            """,
        )
    }
}
