package org.ungoogled.patches.waze

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.smali.ExternalLabel
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

private const val FLOW = "Lcom/waze/gw/AlternativeTraffic;"

private fun MutableMethod.callIndex(name: String) =
    implementation!!.instructions.withIndex().singleOrNull {
        ((it.value as? ReferenceInstruction)?.reference as? MethodReference)?.name == name
    }?.index ?: throw PatchException("Expected one call to $name in $definingClass")

internal fun BytecodePatchContext.applyTrafficHooks() {
    val manager = "com/waze/map/WazeMapNativeManager"
    val renderer = "com/waze/map/opengl/WazeMapRenderer"
    findWazeMethod(manager, "l(Lcom/waze/jni/protos/map/MapVisibleAreaChanged;)V").addInstructions(
        0, """
            iget-object v0, p0, L$manager;->a:Ljava/lang/String;
            invoke-static {p0, p1, v0}, $FLOW->onViewport(Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/String;)V
        """
    )
    findWazeMethod(manager, "c(L$manager;Ljava/lang/String;[B)V").apply {
        replaceInstruction(callIndex("nativePrepareMapContent"),
            "invoke-static {p0, p1, p2}, $FLOW->prepareNative(Ljava/lang/Object;Ljava/lang/String;[B)V")
    }
    findWazeMethod(manager, "a(L$manager;Lcom/waze/jni/protos/map/MapContent;Lg/d/e;)Ljava/lang/Object;").apply {
        replaceInstruction(callIndex("nativeUpdateMapContent"),
            "invoke-static {p0, p2}, $FLOW->commitNative(Ljava/lang/Object;Ljava/lang/String;)V")
    }
    findWazeMethod(renderer, "f()V").apply {
        addInstructions(callIndex("nativeClear"), "invoke-static {v2}, $FLOW->onSurfaceRemoved(Ljava/lang/String;)V")
    }
    findWazeMethod(renderer, "i()V").apply {
        addInstructions(callIndex("nativeDetach"), "invoke-static {v0}, $FLOW->onSurfaceRemoved(Ljava/lang/String;)V")
    }
    findWazeMethod(renderer, "h(Landroid/view/Surface;III)V").apply {
        addInstructions(callIndex("nativeSurfaceCreated") + 2,
            "invoke-static/range {p0 .. p0}, $FLOW->onSurfaceAvailable(Ljava/lang/String;)V")
    }
    findWazeMethod("com/waze/location/LocationNativeManager", "d(Lcom/waze/jni/protos/location/ProviderPosition;)V")
        .addInstructions(0, "invoke-static/range {p1 .. p1}, $FLOW->onVehiclePosition(Ljava/lang/Object;)V")
    findWazeMethod("com/waze/MainActivity", "onCreate(Landroid/os/Bundle;)V")
        .addInstructions(0, "invoke-static {}, $FLOW->onMainCreated()V")
    findWazeMethod("androidx/car/app/Session", "handleLifecycleEvent(Landroidx/lifecycle/Lifecycle\$Event;)V")
        .addInstructions(0, "invoke-static/range {p0 .. p1}, $FLOW->onCarSessionEvent(Ljava/lang/Object;Ljava/lang/Object;)V")

    // The existing CANCEL branch handles streams closed before flow control starts.
    findWazeMethod("d/a/f/s", "j(Z)V").apply {
        if (callIndex("i") != 4 || getInstruction(3).opcode != com.android.tools.smali.dexlib2.Opcode.IGET_OBJECT)
            throw PatchException("Unexpected gRPC stream state check")
        addInstructionsWithLabels(4, "if-eqz v0, :cancel", ExternalLabel("cancel", getInstruction(16)))
    }
}
