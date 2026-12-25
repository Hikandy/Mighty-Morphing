package app.mightymorphing.patches.joey

import app.mightymorphing.patches.shared.Constants.JOEY
import app.mightymorphing.patches.shared.insertAt
import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import com.android.tools.smali.dexlib2.Opcode

private const val HIDE_READ = "Lapp/mightymorphing/extension/joey/HideReadPagination;"

/** No name, so it is not listed in Morphe. Pulled in by mediaHooksPatch (Modern UI and Media and tweaks). */
internal val hideReadLoadMoreHooksPatch = bytecodePatch {
    compatibleWith(JOEY)

    extendWith("extensions/extension.mpe")

    execute {
        val method = HideReadPostsFingerprint.method
        val lastIdx = method.instructions.lastIndex
        if (lastIdx < 0 || method.instructions[lastIdx].opcode != Opcode.RETURN_VOID) {
            throw PatchException("Lx8/j;->D0(Z)V does not end with return-void")
        }

        // Replace the final return-void instead of inserting before it so labels targeting
        // return-void (including Temporary hide read's `if-eqz v6`) land on afterHideRead.
        method.replaceInstruction(
            lastIdx,
            "invoke-static {p0}, $HIDE_READ->afterHideRead(Ljava/lang/Object;)V",
        )
        method.addInstruction("return-void")

        method.insertAt(
            0,
            """
            invoke-static {p0}, $HIDE_READ->beforeHideRead(Ljava/lang/Object;)V
            """,
        )
    }
}
