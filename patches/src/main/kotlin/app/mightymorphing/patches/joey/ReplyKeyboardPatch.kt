package app.mightymorphing.patches.joey

import app.mightymorphing.patches.shared.Constants.JOEY
import app.mightymorphing.patches.shared.insertAt
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.patch.bytecodePatch
import com.android.tools.smali.dexlib2.Opcode

private const val KEYBOARD = "Lapp/mightymorphing/extension/joey/ReplyKeyboard;"

@Suppress("unused")
val replyKeyboardPatch = bytecodePatch(
    name = "Reply auto open keyboard",
    description = "Opens the keyboard automatically when replying to a comment or post, or editing a comment.",
) {
    compatibleWith(JOEY)

    extendWith("extensions/extension.mpe")

    execute {
        val created = ReplyCreateFingerprint.method
        val returning = created.instructions.indexOfLast { it.opcode == Opcode.RETURN_VOID }
        created.insertAt(
            returning,
            """
            invoke-static {p0}, $KEYBOARD->onReplyCreate(Landroid/app/Activity;)V
            """,
        )

        val richReady = RichEditorInitFingerprint.method
        val richReturn = richReady.instructions.indexOfLast { it.opcode == Opcode.RETURN_VOID }
        richReady.insertAt(
            richReturn,
            """
            iget-object v0, p0, Lo/o/joey/Activities/EditorActivity${'$'}l${'$'}a;->b:Lo/o/joey/Activities/EditorActivity${'$'}l;
            iget-object v0, v0, Lo/o/joey/Activities/EditorActivity${'$'}l;->i:Lo/o/joey/Activities/EditorActivity;
            invoke-static {v0}, $KEYBOARD->onRichEditorReady(Landroid/app/Activity;)V
            """,
        )
    }
}
