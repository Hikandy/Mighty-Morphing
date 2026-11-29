package app.mightymorphing.patches.joey

import app.mightymorphing.patches.shared.Constants.JOEY
import app.mightymorphing.patches.shared.indexOfReference
import app.mightymorphing.patches.shared.insertAt
import app.mightymorphing.patches.shared.writeBody
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction

private const val SIDEBAR_PRELOAD = "Lapp/mightymorphing/extension/joey/SidebarPreload;"

private fun MutableMethod.bypassDrawerOpenCheck() {
    val callIndex = indexOfReference("Lja/l;->c0()Z")
    val list = instructions
    if (callIndex + 1 >= list.size || list[callIndex + 1].opcode != Opcode.MOVE_RESULT) {
        throw PatchException("${definingClass}->$name has unexpected instruction after c0()")
    }
    val reg = (list[callIndex + 1] as OneRegisterInstruction).registerA
    if (reg > 15) {
        throw PatchException("${definingClass}->$name register v$reg is out of reach")
    }
    replaceInstruction(callIndex, "nop")
    replaceInstruction(callIndex + 1, "const/4 v$reg, 0x1")
}

@Suppress("unused")
val autoLoadSidebarPatch = bytecodePatch(
    name = "Auto load sidebar",
    description = "Loads the subreddit sidebar automatically as soon as you visit a subreddit instead of waiting until the right drawer is opened.",
) {
    compatibleWith(JOEY)

    extendWith("extensions/extension.mpe")

    execute {
        writeBody(
            BaseSubWithSideBarVisibleFingerprint.method,
            2,
            """
            invoke-super {p0}, Landroidx/fragment/app/b;->T()V
            const/4 v0, 0x0
            iput-boolean v0, p0, Lja/e;->s:Z
            return-void
            """,
        )

        writeBody(
            BaseSubWithSideBarLoadFingerprint.method,
            6,
            """
            iget-object v0, p0, Lja/e;->r:Landroid/view/ViewGroup;
            if-eqz v0, :ret
            const/4 v1, 0x0
            invoke-virtual {v0, v1}, Landroid/view/View;->setVisibility(I)V
            invoke-virtual {p0}, Landroidx/fragment/app/Fragment;->getActivity()Landroidx/fragment/app/FragmentActivity;
            move-result-object v2
            if-eqz v2, :ret
            invoke-static {p1}, Lqd/e;->a(Ljava/lang/String;)Z
            move-result v3
            if-eqz v3, :trending

            iget-boolean v3, p0, Lja/e;->t:Z
            if-nez v3, :recreate_sub
            iget-object v3, p0, Lja/e;->q:Lqd/m;
            invoke-static {v0, v3}, $SIDEBAR_PRELOAD->isCurrent(Landroid/view/ViewGroup;Ljava/lang/Object;)Z
            move-result v3
            if-eqz v3, :recreate_sub
            return-void

            :recreate_sub
            iput-boolean v1, p0, Lja/e;->t:Z
            iget-object v3, p0, Lja/e;->q:Lqd/m;
            if-eqz v3, :no_old_q
            invoke-virtual {v3}, Lqd/m;->c()V
            const/4 v3, 0x0
            iput-object v3, p0, Lja/e;->q:Lqd/m;
            :no_old_q
            iget-object v3, p0, Lja/e;->u:Lqd/q;
            if-eqz v3, :no_old_u_for_sub
            invoke-virtual {v3}, Lqd/q;->c()V
            const/4 v3, 0x0
            iput-object v3, p0, Lja/e;->u:Lqd/q;
            :no_old_u_for_sub
            new-instance v3, Lqd/m;
            invoke-direct {v3, v0, v2, p1}, Lqd/m;-><init>(Landroid/view/ViewGroup;Landroidx/fragment/app/FragmentActivity;Ljava/lang/String;)V
            iput-object v3, p0, Lja/e;->q:Lqd/m;
            invoke-static {v0, v3}, $SIDEBAR_PRELOAD->setCurrent(Landroid/view/ViewGroup;Ljava/lang/Object;)V
            return-void

            :trending
            iget-boolean v3, p0, Lja/e;->t:Z
            if-nez v3, :recreate_trending
            iget-object v3, p0, Lja/e;->u:Lqd/q;
            invoke-static {v0, v3}, $SIDEBAR_PRELOAD->isCurrent(Landroid/view/ViewGroup;Ljava/lang/Object;)Z
            move-result v3
            if-eqz v3, :recreate_trending
            return-void

            :recreate_trending
            iput-boolean v1, p0, Lja/e;->t:Z
            iget-object v3, p0, Lja/e;->u:Lqd/q;
            if-eqz v3, :no_old_u
            invoke-virtual {v3}, Lqd/q;->c()V
            const/4 v3, 0x0
            iput-object v3, p0, Lja/e;->u:Lqd/q;
            :no_old_u
            iget-object v3, p0, Lja/e;->q:Lqd/m;
            if-eqz v3, :no_old_q_for_trending
            invoke-virtual {v3}, Lqd/m;->c()V
            const/4 v3, 0x0
            iput-object v3, p0, Lja/e;->q:Lqd/m;
            :no_old_q_for_trending
            new-instance v3, Lqd/q;
            invoke-direct {v3, v0, v2}, Lqd/q;-><init>(Landroid/view/ViewGroup;Landroidx/fragment/app/FragmentActivity;)V
            iput-object v3, p0, Lja/e;->u:Lqd/q;
            invoke-static {v0, v3}, $SIDEBAR_PRELOAD->setCurrent(Landroid/view/ViewGroup;Ljava/lang/Object;)V

            :ret
            return-void
            """,
        )

        writeBody(
            BaseSubWithSideBarDestroyViewFingerprint.method,
            4,
            """
            iget-object v0, p0, Lja/e;->r:Landroid/view/ViewGroup;
            iget-object v1, p0, Lja/e;->q:Lqd/m;
            const/4 v2, 0x0
            if-eqz v1, :no_q
            invoke-static {v0, v1}, $SIDEBAR_PRELOAD->clearIfCurrent(Landroid/view/ViewGroup;Ljava/lang/Object;)V
            invoke-virtual {v1}, Lqd/m;->c()V
            iput-object v2, p0, Lja/e;->q:Lqd/m;
            :no_q
            iget-object v1, p0, Lja/e;->u:Lqd/q;
            if-eqz v1, :no_u
            invoke-static {v0, v1}, $SIDEBAR_PRELOAD->clearIfCurrent(Landroid/view/ViewGroup;Ljava/lang/Object;)V
            invoke-virtual {v1}, Lqd/q;->c()V
            iput-object v2, p0, Lja/e;->u:Lqd/q;
            :no_u
            invoke-super {p0}, Landroidx/fragment/app/Fragment;->onDestroyView()V
            return-void
            """,
        )

        SubInfoGuyCleanupFingerprint.method.insertAt(
            0,
            """
            iget-object v0, p0, Lqd/h;->e:Lqd/h${'$'}s;
            invoke-static {v0}, Lzd/c;->f(Landroid/os/AsyncTask;)V
            const/4 v0, 0x0
            iput-object v0, p0, Lqd/h;->e:Lqd/h${'$'}s;
            """,
        )

        writeBody(
            SubredditNsfwAcceptFingerprint.method,
            3,
            """
            iget-object v0, p0, Lja/g0${'$'}i;->b:Lja/g0;
            invoke-static {v0}, Lja/g0;->s0(Lja/g0;)V
            iget-boolean v1, v0, Lja/g0;->T:Z
            if-eqz v1, :done
            invoke-virtual {v0}, Landroidx/fragment/app/b;->Q()Z
            move-result v1
            if-eqz v1, :done
            invoke-static {v0}, Lja/g0;->w0(Lja/g0;)V
            :done
            return-void
            """,
        )

        listOf(
            SubredditVisibleFingerprint,
            SubredditRandomResolvedFingerprint,
            SubredditNsfwDeclineFingerprint,
            OcVisibleFingerprint,
            IndiaVisibleFingerprint,
            LifeProTipsVisibleFingerprint,
            AskScienceVisibleFingerprint,
            ScienceVisibleFingerprint,
            DiyVisibleFingerprint,
            IamaVisibleFingerprint,
        ).forEach { it.method.bypassDrawerOpenCheck() }
    }
}
