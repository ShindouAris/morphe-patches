package org.shindouaris.patches.locket.history

import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction

internal fun writesRegister(insn: Instruction, reg: Int): Boolean {
    if (!insn.opcode.setsRegister() || insn !is OneRegisterInstruction) return false
    return insn.registerA == reg || (insn.opcode.setsWideRegister() && insn.registerA + 1 == reg)
}
