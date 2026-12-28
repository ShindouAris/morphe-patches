/*
 * Copyright (C) 2026 k4z3x0r (https://github.com/k4z3x0r/kazexor-patches)
 * Copyright (C) 2026 RyuuseiAkira (https://github.com/RyuuseiAkira/locket-patches)
 * Copyright (C) 2026 toidicakhia
 * Modified by https://github.com/toidicakhia/morphe-app-patches
 * SPDX-License-Identifier: GPL-3.0-or-later
 *
 * This file is part of morphe-app-patches.
 *
 * morphe-app-patches is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * morphe-app-patches is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with morphe-app-patches.  If not, see <https://www.gnu.org/licenses/>.
 */
// Custom Captions Studio patch.

package org.shindouaris.patches.locket.captions

import app.morphe.patcher.patch.*

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.matchSingle
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import org.shindouaris.patches.locket.LocketCategories
import org.shindouaris.patches.locket.LocketMainApplicationOnCreateFingerprint
import org.shindouaris.patches.locket.LocketSendCaptionSectionsCollectorFingerprint
import org.shindouaris.patches.locket.LocketSendViewModelInitFingerprint
import org.shindouaris.patches.locket.extra.locketExtraMenuPatch
import org.shindouaris.patches.locket.camera.locketCaptureBridgePatch
import org.shindouaris.patches.locket.locketConfigConstantsPatch
import org.shindouaris.patches.shared.Constants.LOCKET_COMPATIBILITY

private const val SETTINGS = "Lorg/shindouaris/extension/locket/LocketSettings;"
private const val CAPTION_PRESETS =
    "Lorg/shindouaris/extension/locket/captions/LocketCaptionPresets;"

@Suppress("unused")
val locketCustomCaptionsPatch = patch(
    name = "Dio caption studio",
    description = "Adds a Custom Captions Studio in Locket Extra to design up to 16 custom " +
        "emoji and gradient cards. Includes Dio templates, JSON import and optional AI suggestions.",
    default = true,
) {
    compatibleWith(LOCKET_COMPATIBILITY)
    category(LocketCategories.CAPTIONS)
    dependsOn(locketExtraMenuPatch)
    dependsOn(locketConfigConstantsPatch)
    dependsOn(locketCaptionSheetShortcutsPatch)
    dependsOn(locketCaptureBridgePatch)
    extendWith("extensions/locket-dio.mpe")

    val customCaptions by stringOption(
        key = "customCaptions",
        default = "",
        title = "Initial custom caption cards",
        description = "Optional semicolon-separated emoji|text|#from|#to[|#mid[|#text]] cards " +
            "preloaded into the studio.",
    )

    execute {
        val initialSpec = customCaptions?.trim().orEmpty()
        LocketMainApplicationOnCreateFingerprint.matchSingle().method.apply {
            addInstruction(1, "invoke-static {}, $SETTINGS->markCustomCaptionsStudioPatchApplied()V")
            if (initialSpec.isNotEmpty()) {
                val locals = (implementation?.registerCount ?: 0) - 1
                if (locals < 1) {
                    throw PatchException(
                        "LocketApplication.onCreate has no spare local register for customCaptions.",
                    )
                }
                val escaped = escapeSmaliString(initialSpec)
                addInstructions(
                    2,
                    """
                        const-string v0, "$escaped"
                        invoke-static {v0}, $CAPTION_PRESETS->setPatchCustomPresets(Ljava/lang/String;)V
                    """.trimIndent(),
                )
            }
        }

        // Ld1e.<init>: regs=9, ins=5, p0=v4 (`this`). Hook right before return-void after
        // Ld1e.i (MutableStateFlow<Ln3e>) is initialized so Custom Captions Studio can push
        // live section updates into the active SendViewModel without restarting Locket.
        LocketSendViewModelInitFingerprint.matchSingle().method.apply {
            val returnIndex = instructions.indexOfLast { it.opcode == Opcode.RETURN_VOID }
            if (returnIndex < 0) {
                throw PatchException("SendViewModel constructor (Ld1e.<init>) has no return-void.")
            }
            addInstruction(returnIndex,
                "invoke-static/range {p0 .. p0}, $CAPTION_PRESETS->captureSendViewModel(Ljava/lang/Object;)V")
        }

        // Locket re-emits sections from its startup config every 20s and for each new draft, which
        // would drop cards saved since launch.
        LocketSendCaptionSectionsCollectorFingerprint.matchSingle().method.apply {
            val castIndex = instructions.indexOfFirst {
                it.opcode == Opcode.CHECK_CAST &&
                    (it as ReferenceInstruction).reference.toString() == "Ljava/util/List;"
            }
            if (castIndex < 0) {
                throw PatchException("Caption sections collector has no List branch.")
            }
            val sections = (instructions[castIndex] as OneRegisterInstruction).registerA
            addInstructions(
                castIndex + 1,
                """
                    invoke-static/range {v$sections .. v$sections}, $CAPTION_PRESETS->mergeCustomSection(Ljava/util/List;)Ljava/util/List;
                    move-result-object v$sections
                """.trimIndent(),
            )
        }
    }
}

private fun escapeSmaliString(raw: String): String = buildString(raw.length + 8) {
    for (ch in raw) {
        when (ch) {
            '\\' -> append("\\\\")
            '"' -> append("\\\"")
            '\b' -> append("\\b")
            '\u000C' -> append("\\f")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            else -> if (ch.code < 0x20) {
                append("\\u%04x".format(ch.code))
            } else {
                append(ch)
            }
        }
    }
}
