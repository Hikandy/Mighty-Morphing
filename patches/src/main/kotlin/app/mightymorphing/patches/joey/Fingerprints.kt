package app.mightymorphing.patches.joey

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.literal

object AdsDisabledFingerprint : Fingerprint(
    definingClass = "Lo/o/joey/Activities/BaseActivity;",
    name = "b1",
    returnType = "Z",
    strings = listOf("inside areAdsDisabled"),
)

object InlineAdsFingerprint : Fingerprint(
    definingClass = "Lmb/f;",
    name = "a",
    returnType = "Z",
    strings = listOf("PREF_INLINE_ADS"),
)

object RatePromptFingerprint : Fingerprint(
    definingClass = "Lx8/j;",
    name = "n0",
    returnType = "Z",
    strings = listOf("app_rate_prefs"),
)

object PurchaseErrorPromptFingerprint : Fingerprint(
    definingClass = "Lx8/j;",
    name = "q0",
    returnType = "Z",
    strings = listOf("TROUBLE_GETTING_PURCHASE_DETAILS"),
)

object UpdateNagFingerprint : Fingerprint(
    definingClass = "Lo/o/joey/Activities/HomeActivity;",
    name = "J3",
    returnType = "V",
    filters = listOf(literal(0x1f4)),
)

object InstallerCheckFingerprint : Fingerprint(
    definingClass = "Lo/o/joey/Initializers/ProcessLifeCyleListener;",
    name = "n",
    returnType = "V",
    parameters = listOf("Landroid/content/Context;"),
)

object PlayCheckFingerprint : Fingerprint(
    definingClass = "Lo/o/joey/Initializers/ProcessLifeCyleListener;",
    name = "p",
    returnType = "V",
    parameters = listOf(),
    filters = listOf(literal(0x64)),
)

object PurchasePromptFingerprint : Fingerprint(
    definingClass = "Lua/b;",
    name = "q",
    returnType = "V",
    parameters = listOf("Ljava/util/List;"),
)

object PurchaseDialogFingerprint : Fingerprint(
    definingClass = "Lua/a;",
    name = "r2",
    returnType = "V",
    parameters = listOf("Z"),
    filters = listOf(literal(0x7f1307a7)),
)

object PreviousCrashFingerprint : Fingerprint(
    definingClass = "Lo/o/joey/MyApplication;",
    name = "j",
    returnType = "V",
    custom = { method, _ ->
        method.implementation?.instructions?.any { instruction ->
            instruction is com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction &&
                instruction.reference.toString().contains("didCrashOnPreviousExecution")
        } == true
    },
)

object CrashlyticsToggleFingerprint : Fingerprint(
    definingClass = "Lo/o/joey/MyApplication;",
    name = "u",
    returnType = "V",
    custom = { method, _ ->
        method.implementation?.instructions?.any { instruction ->
            instruction is com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction &&
                instruction.reference.toString().contains("setCrashlyticsCollectionEnabled")
        } == true
    },
)

object RecordExceptionFingerprint : Fingerprint(
    definingClass = "Lcom/google/firebase/crashlytics/FirebaseCrashlytics;",
    name = "recordException",
    returnType = "V",
    parameters = listOf("Ljava/lang/Throwable;"),
)

object SendReportsFingerprint : Fingerprint(
    definingClass = "Lcom/google/firebase/crashlytics/FirebaseCrashlytics;",
    name = "sendUnsentReports",
    returnType = "V",
    parameters = listOf(),
)

object UncaughtHandlerFingerprint : Fingerprint(
    definingClass = "Lcom/google/firebase/crashlytics/internal/common/CrashlyticsController;",
    name = "z",
    returnType = "V",
    custom = { method, _ ->
        method.implementation?.instructions?.any { instruction ->
            instruction is com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction &&
                instruction.reference.toString().contains("setDefaultUncaughtExceptionHandler")
        } == true
    },
)

object NativeCrashFingerprint : Fingerprint(
    definingClass = "Lcom/google/firebase/crashlytics/ndk/FirebaseCrashlyticsNdk;",
    name = "c",
    returnType = "V",
    custom = { method, _ ->
        method.implementation?.instructions?.any { instruction ->
            instruction is com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction &&
                instruction.reference.toString().contains("SignalHandlerInstaller")
        } == true
    },
)

object RedgifsAuthFingerprint : Fingerprint(
    definingClass = "Lod/b;",
    name = "u",
    returnType = "Z",
    strings = listOf("https://api.redgifs.com/v2/oauth/client"),
)

object RedgifsTokenFieldFingerprint : Fingerprint(
    definingClass = "Lod/b;",
    name = "g",
    returnType = "Ljava/lang/String;",
    strings = listOf("access_token"),
)

object RedgifsExpiryFingerprint : Fingerprint(
    definingClass = "Lod/b;",
    name = "h",
    returnType = "J",
    strings = listOf("expires_in"),
)

object RedgifsUrlFingerprint : Fingerprint(
    definingClass = "Lod/b;",
    name = "m",
    returnType = "Ljava/lang/String;",
    strings = listOf("hd", "urls"),
)

object RedgifsResolveFingerprint : Fingerprint(
    definingClass = "Lod/b;",
    name = "n",
    returnType = "Ljava/lang/String;",
    parameters = listOf("Ljava/lang/String;", "Z"),
)

object RedgifsDirectFingerprint : Fingerprint(
    definingClass = "Lab/l;",
    name = "s",
    returnType = "Lab/l\$h;",
    strings = listOf(".mp4", "gfycat.com"),
)

object RedgifsIdFingerprint : Fingerprint(
    definingClass = "Lab/l;",
    name = "G",
    returnType = "Ljava/lang/String;",
    parameters = listOf("Ljava/lang/String;", "L", "Z"),
)

object RedditPreviewFingerprint : Fingerprint(
    definingClass = "Lzd/e0;",
    name = "f",
    returnType = "Ljava/lang/String;",
    strings = listOf("reddit_video_preview", "hls_url"),
)

object SwipeResetFingerprint : Fingerprint(
    definingClass = "Lo/o/joey/CustomViews/AnySwipeLayout;",
    name = "f",
    returnType = "V",
    parameters = listOf(),
)

object SwipeCaptureFingerprint : Fingerprint(
    definingClass = "Lo/o/joey/CustomViews/AnySwipeLayout\$d;",
    name = "onViewCaptured",
    returnType = "V",
)

object ViewerWindowFingerprint : Fingerprint(
    definingClass = "Lzd/p1;",
    name = "b",
    returnType = "V",
    parameters = listOf("Landroid/app/Activity;"),
)

object CommentHtmlFingerprint : Fingerprint(
    definingClass = "Ln9/k;",
    name = "W",
    returnType = "Ljava/lang/String;",
    parameters = listOf(),
    strings = listOf("body_html"),
)

object CommentSetHtmlFingerprint : Fingerprint(
    definingClass = "Lo/o/joey/CustomViews/HTMLTextView;",
    name = "setTextHtml",
    returnType = "V",
    parameters = listOf("Ljava/lang/String;"),
)

object PostGifFingerprint : Fingerprint(
    definingClass = "Lzd/c0;",
    name = "d",
    returnType = "Z",
    parameters = listOf("Landroid/widget/ImageView;", "Ljava/io/File;"),
)

object CommentSpannableFingerprint : Fingerprint(
    definingClass = "Lo/o/joey/CustomViews/HTMLTextView;",
    name = "setSpannable",
    returnType = "V",
    parameters = listOf("Landroid/text/SpannableStringBuilder;"),
)

object CommentLinkTouchFingerprint : Fingerprint(
    definingClass = "Lxa/n;",
    name = "onTouchEvent",
    returnType = "Z",
    parameters = listOf("Landroid/widget/TextView;", "Landroid/text/Spannable;", "Landroid/view/MotionEvent;"),
)

object TutorialSeenFingerprint : Fingerprint(
    definingClass = "Lo/o/joey/Tutorial/a;",
    name = "b",
    returnType = "Z",
    parameters = listOf("Ljava/lang/String;"),
)

object ActivityResultFingerprint : Fingerprint(
    definingClass = "Lo/o/joey/Activities/BaseActivity;",
    name = "onActivityResult",
    returnType = "V",
    parameters = listOf("I", "I", "Landroid/content/Intent;"),
)

object SettingsHookFingerprint : Fingerprint(
    definingClass = "Lo/o/joey/SettingActivities/SettingsActivity;",
    name = "q3",
    returnType = "V",
    parameters = listOf(),
)

object ClientIdFingerprint : Fingerprint(
    definingClass = "Le9/b;",
    name = "a",
    returnType = "Ljava/lang/String;",
    parameters = listOf(),
    filters = listOf(literal(0x7f130807)),
)

object UserAgentFingerprint : Fingerprint(
    definingClass = "Le9/b;",
    name = "c",
    returnType = "Ljava/lang/String;",
    parameters = listOf(),
    strings = listOf("2.1.6.5"),
)

object CredentialsFingerprint : Fingerprint(
    definingClass = "Lt7/a;",
    name = "<init>",
    returnType = "V",
    parameters = listOf(
        "Lnet/dean/jraw/http/a;",
        "Ljava/lang/String;",
        "Ljava/lang/String;",
        "Ljava/lang/String;",
        "Ljava/lang/String;",
        "Ljava/util/UUID;",
        "Ljava/lang/String;",
    ),
)

object LoginCodeCheckFingerprint : Fingerprint(
    definingClass = "Lo/o/joey/Activities/LoginActivity;",
    name = "s3",
    returnType = "Z",
    parameters = listOf("Ljava/lang/String;"),
    strings = listOf("code="),
)

object LoginOverrideFingerprint : Fingerprint(
    definingClass = "Lo/o/joey/Activities/LoginActivity\$d;",
    name = "shouldOverrideUrlLoading",
    returnType = "Z",
    parameters = listOf("Landroid/webkit/WebView;", "Ljava/lang/String;"),
)

object LoginPageLoadFingerprint : Fingerprint(
    definingClass = "Lo/o/joey/Activities/LoginActivity;",
    name = "v3",
    returnType = "V",
    parameters = listOf(),
)

object CommentSearchCreateFingerprint : Fingerprint(
    definingClass = "Lo/o/joey/Activities/CommentSearchActivity;",
    name = "onCreate",
    returnType = "V",
    parameters = listOf("Landroid/os/Bundle;"),
)

object SearchDialogShowFingerprint : Fingerprint(
    definingClass = "Lq1/f;",
    name = "onShow",
    returnType = "V",
    parameters = listOf("Landroid/content/DialogInterface;"),
)

object EditorUploadFingerprint : Fingerprint(
    definingClass = "Lo/o/joey/Activities/EditorActivity;",
    name = "A3",
    returnType = "V",
    parameters = listOf("Ljava/util/List;", "Z"),
)

object CommentSubmitFingerprint : Fingerprint(
    definingClass = "Lnet/dean/jraw/managers/AccountManager;",
    returnType = "Ljava/lang/String;",
    parameters = listOf("Lnet/dean/jraw/models/Contribution;", "Ljava/lang/String;"),
)

object ReplyResultFingerprint : Fingerprint(
    definingClass = "Lo/o/joey/Activities/ReplyActivity\$q;",
    name = "k",
    returnType = "Ljava/lang/String;",
    parameters = listOf("[Ljava/lang/Void;"),
)

object ReplyErrorFingerprint : Fingerprint(
    definingClass = "Lo/o/joey/Activities/ReplyActivity;",
    name = "D4",
    returnType = "V",
    parameters = listOf("Ljava/lang/String;"),
)

object EditSubmitFingerprint : Fingerprint(
    definingClass = "Lnet/dean/jraw/managers/AccountManager;",
    returnType = "V",
    parameters = listOf("Lnet/dean/jraw/models/PublicContribution;", "Ljava/lang/String;"),
)

object GifPickerFingerprint : Fingerprint(
    definingClass = "Lo/o/joey/Activities/EditorActivity\$e;",
    strings = listOf("video/*", "image/gif"),
)

object EditorHostAgreementFingerprint : Fingerprint(
    definingClass = "Lo/o/joey/Activities/EditorActivity;",
    name = "d4",
    returnType = "V",
    parameters = listOf("Landroid/content/Context;", "Ljava/lang/Runnable;"),
    strings = listOf("EXTERNAL_MEDIA_HOST_V4"),
)

object DrawerOpenFingerprint : Fingerprint(
    definingClass = "Lo/o/joey/Activities/HomeActivity\$w0;",
    name = "a",
    returnType = "V",
    parameters = listOf("Landroid/view/View;"),
    strings = listOf("SWIPE_MARGIN_FOR_DRAWER"),
)

object DrawerBuildFingerprint : Fingerprint(
    definingClass = "Lua/b;",
    name = "B",
    returnType = "V",
    parameters = listOf(),
)

object ReplyContextFingerprint : Fingerprint(
    definingClass = "Lo/o/joey/Activities/ReplyActivity;",
    name = "r4",
    returnType = "V",
    parameters = listOf(),
)

object EditorBarFingerprint : Fingerprint(
    definingClass = "Lsb/a;",
    name = "f",
    returnType = "V",
    parameters = listOf(
        "Lo/o/joey/Activities/EditorActivity;",
        "Ljava/lang/String;",
        "Ljava/lang/String;",
    ),
)

object EditorInputFingerprint : Fingerprint(
    definingClass = "Landroidx/appcompat/widget/AppCompatEditText;",
    name = "onCreateInputConnection",
    returnType = "Landroid/view/inputmethod/InputConnection;",
    parameters = listOf("Landroid/view/inputmethod/EditorInfo;"),
)

object LoginPageFinishedFingerprint : Fingerprint(
    definingClass = "Lo/o/joey/Activities/LoginActivity\$d;",
    name = "onPageFinished",
    returnType = "V",
    parameters = listOf("Landroid/webkit/WebView;", "Ljava/lang/String;"),
)


object OpenContentFingerprint : Fingerprint(
    definingClass = "Lfb/a;",
    name = "F",
    returnType = "V",
    parameters = listOf(
        "Landroid/content/Context;",
        "Ljava/lang/String;",
        "Ljava/lang/String;",
        "Ljava/lang/String;",
        "Z",
        "Ljava/lang/Boolean;",
    ),
)

object OpenRedditLinkFingerprint : Fingerprint(
    definingClass = "Lfb/b;",
    name = "j",
    returnType = "V",
    parameters = listOf("Z", "Landroid/content/Context;", "Ljava/lang/String;"),
)

object OpenRedditInternalLinkFingerprint : Fingerprint(
    definingClass = "Lfb/b;",
    name = "l",
    returnType = "V",
    parameters = listOf("Landroid/content/Context;", "Ljava/lang/String;"),
)

object NormalizeRedditLinkFingerprint : Fingerprint(
    definingClass = "Lfb/b;",
    name = "c",
    returnType = "Ljava/lang/String;",
    parameters = listOf("Ljava/lang/String;"),
)

object FilterSettingsCreateFingerprint : Fingerprint(
    definingClass = "Lo/o/joey/SettingActivities/FilterSettings;",
    name = "onCreate",
    returnType = "V",
    parameters = listOf("Landroid/os/Bundle;"),
)

object FilterSettingsPauseFingerprint : Fingerprint(
    definingClass = "Lo/o/joey/SettingActivities/FilterSettings;",
    name = "onPause",
    returnType = "V",
    parameters = listOf(),
)

object SettingsListRowFingerprint : Fingerprint(
    definingClass = "Lzd/c1;",
    name = "b",
    returnType = "V",
    parameters = listOf(
        "Landroid/content/Context;",
        "Ljava/util/List;",
        "Ljava/lang/String;",
        "Landroid/widget/LinearLayout;",
        "Z",
        "Lzd/c1\$e;",
    ),
)

object QuickFilterDialogFingerprint : Fingerprint(
    definingClass = "Lha/b;",
    name = "b",
    returnType = "V",
    parameters = listOf("Landroid/content/Context;", "Z"),
)

object QuickFilterApplyFingerprint : Fingerprint(
    definingClass = "Lha/b\$a;",
    name = "a",
    returnType = "Z",
    parameters = listOf("Lq1/f;", "[Ljava/lang/Integer;", "[Ljava/lang/CharSequence;"),
)

object SubmissionFilterFingerprint : Fingerprint(
    definingClass = "Ls9/b;",
    name = "b",
    returnType = "Z",
    parameters = listOf("Lnet/dean/jraw/models/Submission;"),
)

object SubredditPrefixFilterFingerprint : Fingerprint(
    definingClass = "Lia/i;",
    name = "a",
    returnType = "Z",
    parameters = listOf("Lnet/dean/jraw/models/Submission;"),
)

object BaseActivityPrepareMenuFingerprint : Fingerprint(
    definingClass = "Lo/o/joey/Activities/BaseActivity;",
    name = "onPrepareOptionsMenu",
    returnType = "Z",
    parameters = listOf("Landroid/view/Menu;"),
)
object HomeActivityOnCreateFingerprint : Fingerprint(
    definingClass = "Lo/o/joey/Activities/HomeActivity;",
    name = "onCreate",
    returnType = "V",
    parameters = listOf("Landroid/os/Bundle;"),
)

object ThemeColorFingerprint : Fingerprint(
    definingClass = "Lec/e;",
    name = "l",
    returnType = "Ljava/lang/Integer;",
    parameters = listOf("I", "Landroid/view/View;"),
)

object CardViewInitFingerprint : Fingerprint(
    definingClass = "Lo/o/joey/ConfigViews/CCardView;",
    name = "a",
    returnType = "V",
    parameters = emptyList(),
)

object PostViewFactoryFingerprint : Fingerprint(
    definingClass = "Ljc/k;",
    name = "a",
    returnType = "Landroid/view/View;",
    parameters = listOf("Landroid/view/ViewGroup;", "Ljc/k\$c;", "Ljc/l;"),
)

object TypefaceFingerprint : Fingerprint(
    definingClass = "Lzd/o1;",
    name = "a",
    returnType = "Landroid/graphics/Typeface;",
    parameters = listOf("I"),
)

object PhotoViewerFingerprint : Fingerprint(
    definingClass = "Lo/o/joey/Activities/PhotoViewer;",
    name = "A3",
    returnType = "V",
    parameters = emptyList(),
)

object VActivityFingerprint : Fingerprint(
    definingClass = "Lo/o/joey/Activities/VActivity;",
    name = "onCreate",
    returnType = "V",
    parameters = listOf("Landroid/os/Bundle;"),
)

object MoreChildrenRequestFingerprint : Fingerprint(
    definingClass = "Lnet/dean/jraw/http/j;",
    name = "b",
    returnType = "Lnet/dean/jraw/http/m;",
    parameters = listOf("Lnet/dean/jraw/http/f;"),
)

object ClientRetryFingerprint : Fingerprint(
    definingClass = "Lr7/e;",
    name = "j",
    returnType = "Lnet/dean/jraw/http/m;",
    parameters = listOf("Lnet/dean/jraw/http/f;", "I"),
)

object ClientExecuteFingerprint : Fingerprint(
    definingClass = "Lnet/dean/jraw/http/l;",
    name = "a",
    returnType = "Lnet/dean/jraw/http/m;",
    parameters = listOf("Lnet/dean/jraw/http/f;"),
)

object ResponseBuildFingerprint : Fingerprint(
    definingClass = "Lnet/dean/jraw/http/m;",
    name = "<init>",
    parameters = listOf(
        "Lnet/dean/jraw/http/f;", "Ljava/lang/String;", "Lokhttp3/Headers;", "I",
        "Ljava/lang/String;", "Ljava/lang/String;",
    ),
)

object RequestPaceFingerprint : Fingerprint(
    definingClass = "Lnet/dean/jraw/http/l;",
    name = "e",
    returnType = "V",
    parameters = listOf("I"),
)

object ErrorCardFingerprint : Fingerprint(
    definingClass = "Lx8/h;",
    name = "a",
    returnType = "V",
    parameters = listOf("Lx8/k;", "Lx8/n;"),
)

object ErrorViewFingerprint : Fingerprint(
    definingClass = "Lda/c;",
    name = "a",
    returnType = "Landroid/view/View;",
    parameters = listOf("Landroid/content/Context;", "Lda/a;", "Landroid/view/ViewGroup;", "Z", "Ljava/lang/String;"),
)

object ErrorViewForTypeFingerprint : Fingerprint(
    definingClass = "Lda/c;",
    name = "b",
    returnType = "Landroid/view/View;",
    parameters = listOf("Lzd/u\$b;", "Landroid/content/Context;", "Landroid/view/ViewGroup;", "Z", "Ljava/lang/String;"),
)

/** CommentsFragment.j1(Z): Joey's load of a post's comments. Every pager page runs it as soon as it is created. */
object CommentPageLoadFingerprint : Fingerprint(
    definingClass = "Lja/h;",
    name = "j1",
    returnType = "V",
    parameters = listOf("Z"),
)

/** CommentsFragment.T(): the page has come on screen. */
object CommentPageShownFingerprint : Fingerprint(
    definingClass = "Lja/h;",
    name = "T",
    returnType = "V",
    parameters = listOf(),
)

object DownloadMediaFingerprint : Fingerprint(
    definingClass = "Lo/o/joey/Activities/BaseActivity;",
    name = "y1",
    returnType = "V",
    parameters = listOf("Ljava/lang/String;"),
)

/**
 * HtmlDispaly.s: picks links in a comment or post for Joey's link preview cards.
 */
object LinkPreviewPickFingerprint : Fingerprint(
    definingClass = "Lo/o/joey/CustomViews/HtmlDispaly;",
    name = "s",
    returnType = "V",
    parameters = listOf("Lorg/jsoup/nodes/f;", "Lig/d;"),
)

object ReplyCreateFingerprint : Fingerprint(
    definingClass = "Lo/o/joey/Activities/ReplyActivity;",
    name = "onCreate",
    returnType = "V",
    parameters = listOf("Landroid/os/Bundle;"),
)

object RichEditorInitFingerprint : Fingerprint(
    definingClass = "Lo/o/joey/Activities/EditorActivity\$l\$a;",
    name = "run",
    returnType = "V",
    parameters = listOf(),
)

object AppLovinInitFingerprint : Fingerprint(
    definingClass = "Lcom/applovin/sdk/AppLovinInitProvider;",
    name = "onCreate",
    returnType = "Z",
    parameters = emptyList(),
)

object FacebookAdsInitFingerprint : Fingerprint(
    definingClass = "Lcom/facebook/ads/AudienceNetworkContentProvider;",
    name = "onCreate",
    returnType = "Z",
    parameters = emptyList(),
)

object MobileAdsInitProviderFingerprint : Fingerprint(
    definingClass = "Lcom/google/android/gms/ads/MobileAdsInitProvider;",
    name = "attachInfo",
    returnType = "V",
    parameters = listOf("Landroid/content/Context;", "Landroid/content/pm/ProviderInfo;"),
)

object MobileAdsAppInitFingerprint : Fingerprint(
    definingClass = "Lo/o/joey/MyApplication;",
    name = "t",
    returnType = "V",
    parameters = emptyList(),
    custom = { method, _ ->
        method.implementation?.instructions?.any { instruction ->
            instruction is com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction &&
                instruction.reference.toString().contains("MobileAds;->initialize")
        } == true
    },
)

object GfycatInitFingerprint : Fingerprint(
    definingClass = "Lo/o/joey/MyApplication;",
    name = "y",
    returnType = "V",
    parameters = emptyList(),
    strings = listOf("gfyCatCache"),
)

object FirebaseAnalyticsInitFingerprint : Fingerprint(
    definingClass = "Lo/o/joey/MyApplication;",
    name = "z",
    returnType = "V",
    parameters = emptyList(),
    custom = { method, _ ->
        method.implementation?.instructions?.any { instruction ->
            instruction is com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction &&
                instruction.reference.toString().contains("FirebaseAnalytics;->getInstance")
        } == true
    },
)

object AnalyticsPrefFingerprint : Fingerprint(
    definingClass = "Lmb/n;",
    name = "D",
    returnType = "Z",
    parameters = emptyList(),
    strings = listOf("IS_FIREBASE_ANALYTICS_ENABLED"),
)

object AnalyticsEventFingerprint : Fingerprint(
    definingClass = "Lzd/b;",
    name = "e",
    returnType = "V",
    parameters = listOf("Ljava/lang/String;", "Landroid/os/Bundle;"),
)

object AnalyticsApiMatchFingerprint : Fingerprint(
    definingClass = "Lzd/b;",
    name = "g",
    returnType = "V",
    parameters = listOf("Ljava/lang/String;"),
)

object AnalyticsDailyReportFingerprint : Fingerprint(
    definingClass = "Lzd/b;",
    name = "h",
    returnType = "V",
    parameters = emptyList(),
)

object FirebaseLogEventFingerprint : Fingerprint(
    definingClass = "Lcom/google/firebase/analytics/FirebaseAnalytics;",
    name = "a",
    returnType = "V",
    parameters = listOf("Ljava/lang/String;", "Landroid/os/Bundle;"),
)

object FirebaseScreenTrackFingerprint : Fingerprint(
    definingClass = "Lcom/google/firebase/analytics/FirebaseAnalytics;",
    name = "setCurrentScreen",
    returnType = "V",
    parameters = listOf("Landroid/app/Activity;", "Ljava/lang/String;", "Ljava/lang/String;"),
)

object AppMeasurementReceiverFingerprint : Fingerprint(
    definingClass = "Lcom/google/android/gms/measurement/AppMeasurementReceiver;",
    name = "onReceive",
    returnType = "V",
    parameters = listOf("Landroid/content/Context;", "Landroid/content/Intent;"),
)

object AppMeasurementJobFingerprint : Fingerprint(
    definingClass = "Lcom/google/android/gms/measurement/AppMeasurementJobService;",
    name = "onStartJob",
    returnType = "Z",
    parameters = listOf("Landroid/app/job/JobParameters;"),
)

object AppMeasurementServiceFingerprint : Fingerprint(
    definingClass = "Lcom/google/android/gms/measurement/AppMeasurementService;",
    name = "onStartCommand",
    returnType = "I",
    parameters = listOf("Landroid/content/Intent;", "I", "I"),
)

object DataTransportJobFingerprint : Fingerprint(
    definingClass = "Lcom/google/android/datatransport/runtime/scheduling/jobscheduling/JobInfoSchedulerService;",
    name = "onStartJob",
    returnType = "Z",
    parameters = listOf("Landroid/app/job/JobParameters;"),
)

object DataTransportAlarmFingerprint : Fingerprint(
    definingClass = "Lcom/google/android/datatransport/runtime/scheduling/jobscheduling/AlarmManagerSchedulerBroadcastReceiver;",
    name = "onReceive",
    returnType = "V",
    parameters = listOf("Landroid/content/Context;", "Landroid/content/Intent;"),
)

object PiracyCheckFingerprint : Fingerprint(
    definingClass = "Lo/o/joey/Initializers/ProcessLifeCyleListener;",
    name = "o",
    returnType = "V",
    parameters = listOf("Landroid/content/Context;"),
)

object BillingConnectFingerprint : Fingerprint(
    definingClass = "Lo/o/joey/Billing/BillingDataSource;",
    name = "t0",
    returnType = "V",
    parameters = listOf("Ljava/lang/Runnable;"),
)

object BillingResumeFingerprint : Fingerprint(
    definingClass = "Lo/o/joey/Billing/BillingDataSource;",
    name = "resume",
    returnType = "V",
    parameters = emptyList(),
)

object BaseSubWithSideBarVisibleFingerprint : Fingerprint(
    definingClass = "Lja/e;",
    name = "T",
    returnType = "V",
    parameters = emptyList(),
)

object BaseSubWithSideBarLoadFingerprint : Fingerprint(
    definingClass = "Lja/e;",
    name = "i0",
    returnType = "V",
    parameters = listOf("Ljava/lang/String;"),
)

object BaseSubWithSideBarDestroyViewFingerprint : Fingerprint(
    definingClass = "Lja/e;",
    name = "onDestroyView",
    returnType = "V",
    parameters = emptyList(),
)

object SubInfoGuyCleanupFingerprint : Fingerprint(
    definingClass = "Lqd/h;",
    name = "m",
    returnType = "V",
    parameters = emptyList(),
)

object SubredditVisibleFingerprint : Fingerprint(
    definingClass = "Lja/g0;",
    name = "T",
    returnType = "V",
    parameters = emptyList(),
)

object SubredditRandomResolvedFingerprint : Fingerprint(
    definingClass = "Lja/g0;",
    name = "onEvent",
    returnType = "V",
    parameters = listOf("Lea/b1;"),
)

object SubredditNsfwAcceptFingerprint : Fingerprint(
    definingClass = "Lja/g0\$i;",
    name = "run",
    returnType = "V",
    parameters = emptyList(),
)

object SubredditNsfwDeclineFingerprint : Fingerprint(
    definingClass = "Lja/g0\$j;",
    name = "run",
    returnType = "V",
    parameters = emptyList(),
)

object OcVisibleFingerprint : Fingerprint(
    definingClass = "Lja/u;",
    name = "T",
    returnType = "V",
    parameters = emptyList(),
)

object IndiaVisibleFingerprint : Fingerprint(
    definingClass = "Lad/g;",
    name = "T",
    returnType = "V",
    parameters = emptyList(),
)

object LifeProTipsVisibleFingerprint : Fingerprint(
    definingClass = "Lbd/g;",
    name = "T",
    returnType = "V",
    parameters = emptyList(),
)

object AskScienceVisibleFingerprint : Fingerprint(
    definingClass = "Lmc/g;",
    name = "T",
    returnType = "V",
    parameters = emptyList(),
)

object ScienceVisibleFingerprint : Fingerprint(
    definingClass = "Lpd/g;",
    name = "T",
    returnType = "V",
    parameters = emptyList(),
)

object DiyVisibleFingerprint : Fingerprint(
    definingClass = "Lvc/f;",
    name = "T",
    returnType = "V",
    parameters = emptyList(),
)

object IamaVisibleFingerprint : Fingerprint(
    definingClass = "Lzc/a;",
    name = "T",
    returnType = "V",
    parameters = emptyList(),
)

object RemoteConfigInitFingerprint : Fingerprint(
    definingClass = "Lzd/w0;",
    name = "T0",
    returnType = "V",
    parameters = emptyList(),
)

object RemoteConfigFetchFingerprint : Fingerprint(
    definingClass = "Lzd/w0;",
    name = "m",
    returnType = "V",
    parameters = emptyList(),
)

object SubInfoGuyInitFingerprint : Fingerprint(
    definingClass = "Lqd/h;",
    name = "<init>",
    returnType = "V",
    parameters = listOf("Landroid/view/ViewGroup;", "Ljava/lang/String;"),
)

object SubInfoGuyFetchFingerprint : Fingerprint(
    definingClass = "Lqd/h\$s;",
    name = "i",
    returnType = "Ljava/lang/Void;",
    parameters = listOf("[Ljava/lang/Void;"),
)

object ExoLoadControlFingerprint : Fingerprint(
    definingClass = "Lcom/google/android/exoplayer2/DefaultLoadControl;",
    name = "<init>",
    returnType = "V",
    parameters = emptyList(),
)

object CrashlyticsKeyLogFingerprint : Fingerprint(
    definingClass = "Lzd/p;",
    name = "c",
    returnType = "V",
    parameters = listOf("Ljava/lang/String;", "Ljava/lang/Object;"),
)

object CrashlyticsDeviceInfoFingerprint : Fingerprint(
    definingClass = "Lzd/p;",
    name = "d",
    returnType = "V",
    parameters = emptyList(),
)

object BillingPauseCheckFingerprint : Fingerprint(
    definingClass = "Lo/o/joey/Billing/c;",
    name = "A",
    returnType = "V",
    parameters = emptyList(),
)

object DownloadServiceIdleStopFingerprint : Fingerprint(
    definingClass = "Lo/o/joey/Download/DownloadService\$b;",
    name = "run",
    returnType = "V",
    parameters = emptyList(),
)

object MediaResolverLoadFingerprint : Fingerprint(
    definingClass = "Lid/a;",
    name = "l",
    returnType = "V",
    parameters = listOf("Ljava/lang/String;", "Ljava/lang/String;", "Ljava/lang/String;", "Ljava/lang/String;"),
)

object ExoBuildMediaSourceFingerprint : Fingerprint(
    definingClass = "Lab/c;",
    name = "A0",
    returnType = "Lcom/google/android/exoplayer2/source/MediaSource;",
    parameters = listOf("Landroid/net/Uri;", "Ljava/lang/String;"),
)

object FeedVideoPlayFingerprint : Fingerprint(
    definingClass = "Lx8/f0;",
    name = "m",
    returnType = "V",
    parameters = emptyList(),
)

object FeedVideoPauseFingerprint : Fingerprint(
    definingClass = "Lx8/f0;",
    name = "o",
    returnType = "V",
    parameters = emptyList(),
)

object FeedVideoResetFingerprint : Fingerprint(
    definingClass = "Lx8/f0;",
    name = "t",
    returnType = "V",
    parameters = emptyList(),
)

object DownloadStartFingerprint : Fingerprint(
    definingClass = "Lo/o/joey/Activities/BaseActivity;",
    name = "x1",
    returnType = "V",
    parameters = emptyList(),
)

object OpenYouTubeActivityFingerprint : Fingerprint(
    definingClass = "Lfb/a;",
    name = "I",
    returnType = "V",
    parameters = listOf("Landroid/content/Context;", "Ljava/lang/String;"),
)

object DataTransportJobScheduleFingerprint : Fingerprint(
    definingClass = "Lcom/google/android/datatransport/runtime/scheduling/jobscheduling/JobInfoScheduler;",
    name = "b",
    returnType = "V",
    parameters = listOf(
        "Lcom/google/android/datatransport/runtime/TransportContext;",
        "I",
        "Z",
    ),
)

object CrashlyticsDataCollectionEnabledFingerprint : Fingerprint(
    definingClass = "Lcom/google/firebase/crashlytics/internal/common/DataCollectionArbiter;",
    name = "d",
    returnType = "Z",
    parameters = emptyList(),
)

object CrashlyticsSetDataCollectionFingerprint : Fingerprint(
    definingClass = "Lcom/google/firebase/crashlytics/internal/common/DataCollectionArbiter;",
    name = "g",
    returnType = "V",
    parameters = listOf("Ljava/lang/Boolean;"),
)

object CrashlyticsGrantDataCollectionFingerprint : Fingerprint(
    definingClass = "Lcom/google/firebase/crashlytics/internal/common/DataCollectionArbiter;",
    name = "c",
    returnType = "V",
    parameters = listOf("Z"),
)

object BootMailScheduleFingerprint : Fingerprint(
    definingClass = "Lo/o/joey/NotificationStuff/BootBroadCastReceiver;",
    name = "a",
    returnType = "V",
    parameters = emptyList(),
)

object BootTrackScheduleFingerprint : Fingerprint(
    definingClass = "Lo/o/joey/NotificationStuff/BootBroadCastReceiver;",
    name = "b",
    returnType = "V",
    parameters = emptyList(),
)

object MailNotificationScheduleFingerprint : Fingerprint(
    definingClass = "Ldb/a;",
    name = "j",
    returnType = "V",
    parameters = emptyList(),
)

object TrackNotificationScheduleFingerprint : Fingerprint(
    definingClass = "Ldb/c;",
    name = "e",
    returnType = "V",
    parameters = emptyList(),
)

object TrackedPostsAddFingerprint : Fingerprint(
    definingClass = "Lk9/a;",
    name = "i",
    returnType = "V",
    parameters = listOf("Lnet/dean/jraw/models/Submission;"),
)

object TrackedPostsRemoveFingerprint : Fingerprint(
    definingClass = "Lk9/a;",
    name = "k",
    returnType = "Z",
    parameters = listOf("Ljava/lang/String;"),
)

object HomeActivityPauseFingerprint : Fingerprint(
    definingClass = "Lo/o/joey/Activities/HomeActivity;",
    name = "onPause",
    returnType = "V",
    parameters = emptyList(),
)

object HomeActivityStopFingerprint : Fingerprint(
    definingClass = "Lo/o/joey/Activities/HomeActivity;",
    name = "onStop",
    returnType = "V",
    parameters = emptyList(),
)

object HomeActivityResumeFingerprint : Fingerprint(
    definingClass = "Lo/o/joey/Activities/HomeActivity;",
    name = "onResume",
    returnType = "V",
    parameters = emptyList(),
)

object BaseActivityWindowFocusFingerprint : Fingerprint(
    definingClass = "Lo/o/joey/Activities/BaseActivity;",
    name = "onWindowFocusChanged",
    returnType = "V",
    parameters = listOf("Z"),
)

object ExoPrepareMediaFingerprint : Fingerprint(
    definingClass = "Lab/c;",
    name = "e1",
    returnType = "V",
    parameters = listOf("Z", "Landroid/net/Uri;", "Z"),
)

object ExoResumePlaybackFingerprint : Fingerprint(
    definingClass = "Lab/c;",
    name = "h1",
    returnType = "V",
    parameters = emptyList(),
)

object HideReadPostsFingerprint : Fingerprint(
    definingClass = "Lx8/j;",
    name = "D0",
    returnType = "V",
    parameters = listOf("Z"),
)

object PeekActionFingerprint : Fingerprint(
    definingClass = "Lxd/a;",
    name = "b",
    returnType = "V",
    parameters = listOf("Landroid/view/View;", "I"),
)
