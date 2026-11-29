package app.mightymorphing.patches.joey

import app.mightymorphing.patches.shared.Constants.JOEY
import app.mightymorphing.patches.shared.insertAt
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction

private const val SETTINGS = "Lapp/mightymorphing/extension/joey/MorpheSettings;"

@Suppress("unused")
val moreLinkPreviewsPatch = bytecodePatch(
    name = "More link previews",
    description = "Removes Joey's 4-link preview limit in posts and comments, with an option to pick a preset, custom cap, or Unlimited in Joey Settings - Morphe Settings.",
) {
    compatibleWith(JOEY)

    dependsOn(problemReportPatch)

    extendWith("extensions/extension.mpe")

    execute {
        val pick = LinkPreviewPickFingerprint.method
        val insns = pick.instructions
        val capIndex = (0 until insns.size - 1).firstOrNull { index ->
            val current = insns[index]
            current.opcode == Opcode.CONST_4 &&
                current is NarrowLiteralInstruction &&
                current.narrowLiteral == 4 &&
                insns[index + 1].opcode == Opcode.IF_GE
        } ?: throw PatchException("HtmlDispaly.s has no 4-link preview cap")

        val register = (insns[capIndex] as? OneRegisterInstruction)?.registerA
            ?: throw PatchException("HtmlDispaly.s link preview cap instruction holds no register")
        if (register > 15) {
            throw PatchException("HtmlDispaly.s link preview cap register v$register is out of reach")
        }

        // Insert right after `const/4 vX, 0x4` so labels stay anchored and vX gets overwritten before `if-ge`.
        pick.insertAt(
            capIndex + 1,
            """
            invoke-static {}, $SETTINGS->linkPreviewLimit()I
            move-result v$register
            """,
        )

        SettingsHookFingerprint.method.insertAt(
            0,
            """
            invoke-static {}, $SETTINGS->enableLinkPreviews()V
            invoke-static {p0}, $SETTINGS->attach(Landroid/app/Activity;)V
            """,
        )
    }
}
