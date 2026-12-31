package org.ungoogled.patches.maps.car

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.util.proxy.mutableTypes.MutableField.Companion.toMutable
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod.Companion.toMutable
import app.morphe.patcher.util.smali.ExternalLabel
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.MutableMethodImplementation
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.immutable.ImmutableField
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import org.ungoogled.patches.maps.ui.sharedExtensionPatch

private const val LIMIT_VOICE = "Lorg/ungoogled/car/WazeLimitAnnouncement;"
private const val VOICE_CONTROLLER = "Lbmxs;"
private const val SPEECH_MESSAGE = "Lbncc;"
private const val TOKEN = "uaWazeLimitToken"

/** Maps 26.44.06's host voice pipeline, shared by normal guidance and traffic reports. */
internal val mapsLimitVoicePatch = bytecodePatch(
    description = "Queues Waze speed limit announcements through Maps' own voice guidance controller.",
) {
    dependsOn(sharedExtensionPatch)

    execute {
        val controller = mutableClassDefBy(VOICE_CONTROLLER)
        if ("Lbnaz;" !in controller.interfaces) throw PatchException("Maps voice controller changed")
        val constructor = controller.methods.singleOrNull { it.name == "<init>" }
            ?: throw PatchException("Maps voice controller constructor changed")
        val returns = constructor.implementation?.instructions?.mapIndexedNotNull { index, insn ->
            index.takeIf { insn.opcode == Opcode.RETURN_VOID }
        }.orEmpty()
        if (returns.size != 1) throw PatchException("Maps voice controller has unexpected constructor exits")
        constructor.addInstruction(
            returns.single(),
            "invoke-static/range { p0 .. p0 }, $LIMIT_VOICE->onGuidanceAudio(Ljava/lang/Object;)V",
        )

        val queue = controller.methods.singleOrNull {
            it.name == "j" && it.parameterTypes.map(CharSequence::toString) ==
                listOf(SPEECH_MESSAGE, "Lbnbc;", "Lbnay;") &&
                it.returnType == "Lcom/google/common/util/concurrent/ListenableFuture;"
        } ?: throw PatchException("Maps voice queue signature changed")
        val queueSignature = queue.parameterTypes.joinToString("", "(", ")") + queue.returnType
        val message = mutableClassDefBy(SPEECH_MESSAGE)
        val messageConstructor = message.methods.singleOrNull { it.name == "<init>" }
            ?: throw PatchException("Maps speech message constructor changed")
        val messageSignature = "(Lbncb;Lyda;Ljava/lang/String;Ljava/lang/String;Lybl;Lcnaq;ILcboo;Lcjdp;Lbjpd;Z)V"
        if (messageConstructor.parameterTypes.joinToString("", "(", ")V") != messageSignature) {
            throw PatchException("Maps speech message signature changed")
        }
        message.fields.add(ImmutableField(SPEECH_MESSAGE, TOKEN, "I", AccessFlags.PUBLIC.value,
            null, null, null).toMutable())

        val worker = mutableClassDefBy("Lbmxk;")
        val run = worker.methods.singleOrNull {
            it.name == "call" && it.parameterTypes.isEmpty() && it.returnType == "Ljava/lang/Object;"
        } ?: throw PatchException("Maps voice queue worker changed")
        val refs = run.implementation?.instructions?.mapNotNull { (it as? ReferenceInstruction)?.reference as? FieldReference }
            .orEmpty()
        if (refs.none { it.definingClass == VOICE_CONTROLLER && it.name == "p" && it.type == "Lbnad;" }
            || refs.none { it.definingClass == "Lbnad;" && it.name == "e" && it.type == SPEECH_MESSAGE }
            || (run.implementation?.registerCount ?: 0) !in 3..16) {
            throw PatchException("Maps voice queue worker layout changed")
        }
        // This callable runs on the stock serial executor. Check both current and pending guidance
        // here, where Maps would normally stop the current job to play the new one.
        val stock = run.implementation!!.instructions.first()
        run.addInstructionsWithLabels(
            0,
            """
                iget-object v0, p0, Lbmxk;->c:Lbnad;
                iget-object v0, v0, Lbnad;->e:$SPEECH_MESSAGE
                if-eqz v0, :stock
                iget v0, v0, $SPEECH_MESSAGE->$TOKEN:I
                if-eqz v0, :stock
                invoke-static {v0}, $LIMIT_VOICE->allowQueuedSpeech(I)Z
                move-result v0
                if-eqz v0, :drop
                iget-object v0, p0, Lbmxk;->a:$VOICE_CONTROLLER
                iget-object v1, v0, $VOICE_CONTROLLER->p:Lbnad;
                if-nez v1, :drop
                iget-object v1, v0, $VOICE_CONTROLLER->q:Lbnad;
                if-eqz v1, :stock
                :drop
                const/4 v0, 0x0
                return-object v0
            """,
            ExternalLabel("stock", stock),
        )

        val extension = mutableClassDefBy(LIMIT_VOICE)
        val stub = extension.methods.single { it.name == "enqueue" }
        extension.methods.remove(stub)
        extension.methods.add(
            ImmutableMethod(LIMIT_VOICE, stub.name, stub.parameters, stub.returnType,
                stub.accessFlags, stub.annotations, stub.hiddenApiRestrictions,
                MutableMethodImplementation(15)).toMutable().apply {
                // OTHER is the same free-text message type Maps uses for runtime-generated speech.
                // TRAFFIC_REPORT uses Maps' alert audio routing and mute behavior.
                addInstructions(
                    0,
                    """
                        check-cast p0, $VOICE_CONTROLLER
                        new-instance v0, $SPEECH_MESSAGE
                        sget-object v1, Lbncb;->l:Lbncb;
                        const/4 v2, 0x0
                        move-object v3, p1
                        const/4 v4, 0x0
                        const/4 v5, 0x0
                        const/4 v6, 0x0
                        const/4 v7, -0x1
                        const/4 v8, 0x0
                        const/4 v9, 0x0
                        const/4 v10, 0x0
                        const/4 v11, 0x0
                        invoke-direct/range {v0 .. v11}, $SPEECH_MESSAGE-><init>$messageSignature
                        iput p2, v0, $SPEECH_MESSAGE->$TOKEN:I
                        sget-object v1, Lbnbc;->g:Lbnbc;
                        invoke-virtual {p0, v0, v1, v2}, $VOICE_CONTROLLER->j$queueSignature
                        return-void
                    """,
                )
            },
        )
    }
}
