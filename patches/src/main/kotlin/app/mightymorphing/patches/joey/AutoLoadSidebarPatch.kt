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
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction

private const val SIDEBAR_PRELOAD = "Lapp/mightymorphing/extension/joey/SidebarPreload;"
private const val ACCOUNT_MGR = "Le9/c;"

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
    description = "Loads the subreddit sidebar automatically with a 350 ms settle debounce for ViewPager swipes and an account-scoped in-memory cache so revisiting recent tabs does not re-fetch sidebar info.",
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
            invoke-virtual {p0}, Landroidx/fragment/app/b;->N()Z
            move-result v1
            if-eqz v1, :immediate_load
            invoke-virtual {p0}, Lja/l;->c0()Z
            move-result v1
            if-nez v1, :immediate_load
            invoke-static {v0, p0, p1}, $SIDEBAR_PRELOAD->deferIfNeeded(Landroid/view/ViewGroup;Ljava/lang/Object;Ljava/lang/String;)Z
            move-result v1
            if-eqz v1, :immediate_load
            return-void

            :immediate_load
            invoke-static {v0}, $SIDEBAR_PRELOAD->cancelPending(Landroid/view/ViewGroup;)V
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
            invoke-static {v0, p0}, $SIDEBAR_PRELOAD->cancelPendingFor(Landroid/view/ViewGroup;Ljava/lang/Object;)V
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

        SubInfoGuyInitFingerprint.method.apply {
            val asyncTaskStart = instructions.indexOfFirst { ins ->
                ins.opcode == Opcode.NEW_INSTANCE &&
                    (ins as? ReferenceInstruction)?.reference?.toString() == "Lqd/h${'$'}s;"
            }
            if (asyncTaskStart < 0) {
                throw PatchException("${definingClass}->$name has no new-instance Lqd/h\$s;")
            }
            insertAt(
                asyncTaskStart,
                """
                invoke-static {}, $ACCOUNT_MGR->q()$ACCOUNT_MGR
                move-result-object v0
                if-eqz v0, :anon_cache_get
                invoke-virtual {v0}, $ACCOUNT_MGR->o()Ljava/lang/String;
                move-result-object v0
                goto :do_cache_get
                :anon_cache_get
                const-string v0, ""
                :do_cache_get
                invoke-static {v0, p2}, $SIDEBAR_PRELOAD->getCached(Ljava/lang/String;Ljava/lang/String;)Ljava/lang/Object;
                move-result-object v0
                if-eqz v0, :cache_miss
                check-cast v0, Lnet/dean/jraw/models/Subreddit;
                iput-object v0, p0, Lqd/h;->d:Lnet/dean/jraw/models/Subreddit;
                iget-object v0, p0, Lqd/h;->b:Landroid/widget/FrameLayout;
                if-eqz v0, :no_loading_frame
                invoke-virtual {v0}, Landroid/view/ViewGroup;->removeAllViews()V
                const/16 v2, 0x8
                invoke-virtual {v0, v2}, Landroid/view/View;->setVisibility(I)V
                :no_loading_frame
                iget-object v0, p0, Lqd/h;->c:Landroid/view/View;
                if-eqz v0, :no_content_view
                const/4 v2, 0x0
                invoke-virtual {v0, v2}, Landroid/view/View;->setVisibility(I)V
                :no_content_view
                invoke-static {}, Lec/e;->q()Lec/e;
                move-result-object v0
                invoke-virtual {v0, p0}, Lec/e;->c(Lec/e${'$'}c;)V
                invoke-static {p0}, Lqd/h;->c(Lqd/h;)V
                return-void
                :cache_miss
                """,
            )
        }

        SubInfoGuyFetchFingerprint.method.apply {
            val subNameIns = instructions[indexOfReference("Lqd/h;->g:Ljava/lang/String;")]
            val storeIdx = indexOfReference("Lqd/h;->d:Lnet/dean/jraw/models/Subreddit;")
            val storeIns = instructions[storeIdx]
            val subNameReg = (subNameIns as? TwoRegisterInstruction)?.registerA
                ?: throw PatchException("${definingClass}->$name unexpected sub name reg")
            val modelReg = (storeIns as? TwoRegisterInstruction)?.registerA
                ?: throw PatchException("${definingClass}->$name unexpected model reg")
            val scratchReg = (storeIns as? TwoRegisterInstruction)?.registerB
                ?: throw PatchException("${definingClass}->$name unexpected scratch reg")
            if (subNameReg > 15 || modelReg > 15 || scratchReg > 15 ||
                scratchReg == subNameReg || scratchReg == modelReg
            ) {
                throw PatchException(
                    "${definingClass}->$name unsafe regs v$scratchReg/v$subNameReg/v$modelReg",
                )
            }
            insertAt(
                storeIdx + 1,
                """
                if-eqz v$modelReg, :skip_cache_put
                invoke-static {}, $ACCOUNT_MGR->q()$ACCOUNT_MGR
                move-result-object v$scratchReg
                if-eqz v$scratchReg, :anon_cache_put
                invoke-virtual {v$scratchReg}, $ACCOUNT_MGR->o()Ljava/lang/String;
                move-result-object v$scratchReg
                goto :do_cache_put
                :anon_cache_put
                const-string v$scratchReg, ""
                :do_cache_put
                invoke-static {v$scratchReg, v$subNameReg, v$modelReg}, $SIDEBAR_PRELOAD->putCached(Ljava/lang/String;Ljava/lang/String;Ljava/lang/Object;)V
                :skip_cache_put
                """,
            )
        }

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
