package org.ungoogled.patches.maps.ui.fastestroute

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.util.smali.ExternalLabel
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import org.ungoogled.patches.maps.ui.activityContextHookPatch
import org.ungoogled.patches.maps.ui.applicationStartHookPatch
import org.ungoogled.patches.maps.ui.customization.customizationScreenPatch
import org.ungoogled.patches.maps.ui.markPatched
import org.ungoogled.patches.maps.ui.sharedExtensionPatch
import org.ungoogled.patches.shared.Constants.COMPATIBILITY_MAPS

private const val FASTEST_ROUTE = "Lorg/ungoogled/ui/FastestRoute;"

private fun Instruction.methodRef() = (this as? ReferenceInstruction)?.reference as? MethodReference
private fun Instruction.fieldRef() = (this as? ReferenceInstruction)?.reference as? FieldReference
private fun Instruction.stringLit() = ((this as? ReferenceInstruction)?.reference as? StringReference)?.string

@Suppress("unused")
val fastestRoutePatch = bytecodePatch(
    name = "Fastest route",
    description = "Adds a Customization > Misc Features toggle (off by default) for phone car and motorcycle trips " +
        "that disables fuel-efficient routing while keeping avoid options, picks the earliest-ETA route in preview, " +
        "auto-switches to faster routes during navigation based on a configurable time-saved threshold, and optionally " +
        "runs bounded silent Trip Updates to catch traffic jams earlier.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_MAPS)
    dependsOn(sharedExtensionPatch, activityContextHookPatch, applicationStartHookPatch, customizationScreenPatch)

    execute {
        markPatched("fastestRoutePatched")
        patchEcoRouting()
        patchRoutePreview()
        patchNavigationLifecycleAndTick()
        patchTripUpdateCallbacks()
    }
}

private fun BytecodePatchContext.patchEcoRouting() {
    // Hook A: Lyfk.i(Layje)Z is the sole reader of Lazqv.eH (prefer_fuel_efficient_routing_opt_out).
    val optOutMethod = mutableClassDefBy("Lyfk;").methods.singleOrNull {
        it.name == "i" &&
            it.parameterTypes.map(CharSequence::toString) == listOf("Layje;") &&
            it.returnType == "Z"
    } ?: throw PatchException("Maps' eco-routing preference reader (Lyfk.i) was not found")

    val optOutImpl = optOutMethod.implementation
        ?: throw PatchException("Lyfk.i has no implementation")
    val optOutInsns = optOutImpl.instructions.toList()
    val hasEcoKey = optOutInsns.any {
        val f = it.fieldRef()
        it.opcode == Opcode.SGET_OBJECT && f?.definingClass == "Lazqv;" && f.name == "eH"
    }
    if (!hasEcoKey) {
        throw PatchException("Lyfk.i no longer reads Lazqv.eH (prefer_fuel_efficient_routing_opt_out)")
    }
    val originalFirst = optOutInsns.first()
    if (originalFirst.opcode != Opcode.MONITOR_ENTER) {
        throw PatchException("Lyfk.i no longer starts with monitor-enter")
    }
    if (optOutImpl.registerCount < 3) {
        throw PatchException("Lyfk.i needs at least 1 local register, found ${optOutImpl.registerCount}")
    }
    // Insert BEFORE monitor-enter so returning false never leaves the monitor locked.
    optOutMethod.addInstructionsWithLabels(
        0,
        """
            invoke-static {}, $FASTEST_ROUTE->shouldDisableEcoRouting()Z
            move-result v0
            if-eqz v0, :stock
            const/4 v0, 0x0
            return v0
        """,
        ExternalLabel("stock", originalFirst),
    )

    // Hook B: Laeac.bS(Lcqlj, Lwww)V masks cached Lwwt.e for both DRIVE and TWO_WHEELER protos.
    val serializeMethod = mutableClassDefBy("Laeac;").methods.singleOrNull {
        it.name == "bS" &&
            it.parameterTypes.map(CharSequence::toString) == listOf("Lcqlj;", "Lwww;") &&
            it.returnType == "V"
    } ?: throw PatchException("Maps' route options serializer (Laeac.bS) was not found")

    val serInsns = serializeMethod.implementation?.instructions?.toList()
        ?: throw PatchException("Laeac.bS has no implementation")
    val ecoSgetIdx = serInsns.indices.singleOrNull { idx ->
        val f = serInsns[idx].fieldRef()
        serInsns[idx].opcode == Opcode.SGET_OBJECT &&
            f?.definingClass == "Lwwt;" && f.name == "e" && f.type == "Lwwt;"
    } ?: throw PatchException("Laeac.bS no longer checks Lwwt.e")

    val containsRef = serInsns.getOrNull(ecoSgetIdx + 1)?.methodRef()
    if (containsRef?.definingClass != "Lbwri;" || containsRef.name != "contains") {
        throw PatchException("Laeac.bS no longer calls Lbwri.contains after reading Lwwt.e")
    }
    val moveResult = serInsns.getOrNull(ecoSgetIdx + 2)
    if (moveResult?.opcode != Opcode.MOVE_RESULT) {
        throw PatchException("Laeac.bS move-result after Lwwt.e contains check was not found")
    }
    val reg = (moveResult as OneRegisterInstruction).registerA
    val invoke = if (reg <= 15) {
        "invoke-static {v$reg}, $FASTEST_ROUTE->filterEcoFlag(Z)Z"
    } else {
        "invoke-static/range {v$reg .. v$reg}, $FASTEST_ROUTE->filterEcoFlag(Z)Z"
    }
    serializeMethod.addInstructions(
        ecoSgetIdx + 3,
        """
            $invoke
            move-result v$reg
        """,
    )
}

private fun BytecodePatchContext.patchRoutePreview() {
    val previewMethod = mutableClassDefBy("Lwuu;").methods.singleOrNull { m ->
        m.name == "k" && m.returnType == "V" &&
            m.implementation?.instructions?.any { ins ->
                val ref = ins.methodRef()
                ref?.definingClass == "Lwtz;" && ref.name == "f" &&
                    ref.parameterTypes.map(CharSequence::toString) == listOf("Lwvp;", "Ljava/util/Map;") &&
                    ref.returnType == "Lcom/google/common/collect/ImmutableList;"
            } == true
    } ?: throw PatchException("Maps' fresh route preview builder (Lwuu.k) was not found")

    val insns = previewMethod.implementation!!.instructions.toList()
    val callIdx = insns.indices.singleOrNull { idx ->
        val ref = insns[idx].methodRef()
        ref?.definingClass == "Lwtz;" && ref.name == "f" &&
            ref.parameterTypes.map(CharSequence::toString) == listOf("Lwvp;", "Ljava/util/Map;") &&
            ref.returnType == "Lcom/google/common/collect/ImmutableList;"
    } ?: throw PatchException("Lwuu.k no longer has a single Lwtz.f call")

    val call = insns[callIdx] as? FiveRegisterInstruction
        ?: throw PatchException("Lwuu.k Lwtz.f call is not in 35c format")
    val result = insns.getOrNull(callIdx + 1)
    if (result?.opcode != Opcode.MOVE_RESULT_OBJECT) {
        throw PatchException("Lwuu.k move-result-object after Lwtz.f was not found")
    }
    val lwvpReg = call.registerD
    val listReg = (result as OneRegisterInstruction).registerA
    if (lwvpReg > 15 || listReg > 15) {
        throw PatchException("Lwuu.k preview registers out of 4-bit range (lwvp=v$lwvpReg, list=v$listReg)")
    }
    previewMethod.addInstructions(
        callIdx + 2,
        "invoke-static {v$lwvpReg, v$listReg}, $FASTEST_ROUTE->onDirectionsPreview(Ljava/lang/Object;Ljava/lang/Object;)V",
    )
}

private fun BytecodePatchContext.patchNavigationLifecycleAndTick() {
    val navClass = mutableClassDefBy("Lbmcb;")

    val startMethod = navClass.methods.singleOrNull {
        it.name == "z" &&
            it.parameterTypes.map(CharSequence::toString) == listOf("Lycm;", "Lcnaq;", "Z") &&
            it.returnType == "Z"
    } ?: throw PatchException("Maps' NavigationInternal.startNavigating (Lbmcb.z) was not found")
    if (startMethod.implementation?.instructions?.any { it.stringLit() == "NavigationInternal.startNavigating" } != true) {
        throw PatchException("Lbmcb.z no longer contains NavigationInternal.startNavigating")
    }
    val switchExists = navClass.methods.any { m ->
        m.name == "A" &&
            m.parameterTypes.map(CharSequence::toString) == listOf("Ljava/lang/String;") &&
            m.returnType == "Z" &&
            m.implementation?.instructions?.any { it.stringLit() == "NavigationInternal.switchRoute" } == true
    }
    if (!switchExists) {
        throw PatchException("Maps' NavigationInternal.switchRoute (Lbmcb.A) was not found")
    }
    startMethod.addInstructions(
        0,
        "invoke-static {}, $FASTEST_ROUTE->onNavigationStart()V",
    )

    val stopMethod = navClass.methods.singleOrNull {
        it.name == "c" &&
            it.parameterTypes.map(CharSequence::toString) == listOf("Z") &&
            it.returnType == "V"
    } ?: throw PatchException("Maps' NavigationInternal stop method (Lbmcb.c) was not found")
    stopMethod.addInstructions(
        0,
        "invoke-static {}, $FASTEST_ROUTE->onNavigationStop()V",
    )

    val tickMethod = navClass.methods.singleOrNull {
        it.name == "q" &&
            !AccessFlags.STATIC.isSet(it.accessFlags) &&
            it.parameterTypes.map(CharSequence::toString) == listOf("Lajeb;") &&
            it.returnType == "V"
    } ?: throw PatchException("Maps' NavigationInternal tick method (Lbmcb.q) was not found")
    val tickImpl = tickMethod.implementation ?: throw PatchException("Lbmcb.q has no implementation")
    if (tickImpl.registerCount < 2) {
        throw PatchException("Lbmcb.q registerCount too small: ${tickImpl.registerCount}")
    }
    tickMethod.addInstructions(
        0,
        "invoke-static {p0, p1}, $FASTEST_ROUTE->onNavigationTick(Ljava/lang/Object;Ljava/lang/Object;)V",
    )
}

private fun BytecodePatchContext.patchTripUpdateCallbacks() {
    val callbackClass = mutableClassDefBy("Lbmca;")

    val failMethod = callbackClass.methods.singleOrNull {
        it.name == "a" &&
            it.parameterTypes.map(CharSequence::toString) == listOf("Ljava/lang/Throwable;") &&
            it.returnType == "V"
    } ?: throw PatchException("Maps' Trip Update failure callback (Lbmca.a) was not found")
    failMethod.addInstructions(
        0,
        "invoke-static {}, $FASTEST_ROUTE->onTripUpdateFailed()V",
    )

    val successMethod = callbackClass.methods.singleOrNull {
        it.name == "b" &&
            it.parameterTypes.map(CharSequence::toString) == listOf("Ljava/lang/Object;") &&
            it.returnType == "V"
    } ?: throw PatchException("Maps' Trip Update callback (Lbmca.b) was not found")

    val insns = successMethod.implementation?.instructions?.toList()
        ?: throw PatchException("Lbmca.b has no implementation")
    val failIdx = insns.indices.singleOrNull { insns[it].stringLit() == "Trip update failed" }
        ?: throw PatchException("Lbmca.b no longer contains \"Trip update failed\"")
    val successIdx = insns.indices.singleOrNull { idx ->
        val f = insns[idx].fieldRef()
        insns[idx].opcode == Opcode.IPUT_WIDE &&
            f?.definingClass == "Lbmcb;" && f.name == "v" && f.type == "J"
    } ?: throw PatchException("Lbmca.b no longer updates Lbmcb.v timestamp")

    val lbmcbReg = (insns[successIdx] as TwoRegisterInstruction).registerB
    val successInvoke = if (lbmcbReg <= 15) {
        "invoke-static {v$lbmcbReg}, $FASTEST_ROUTE->onTripUpdateSuccess(Ljava/lang/Object;)V"
    } else {
        "invoke-static/range {v$lbmcbReg .. v$lbmcbReg}, $FASTEST_ROUTE->onTripUpdateSuccess(Ljava/lang/Object;)V"
    }

    // Insert at the higher instruction index first so the lower index does not shift.
    if (successIdx > failIdx) {
        successMethod.addInstructions(successIdx + 1, successInvoke)
        successMethod.addInstructions(failIdx + 1, "invoke-static {}, $FASTEST_ROUTE->onTripUpdateFailed()V")
    } else {
        successMethod.addInstructions(failIdx + 1, "invoke-static {}, $FASTEST_ROUTE->onTripUpdateFailed()V")
        successMethod.addInstructions(successIdx + 1, successInvoke)
    }
}
