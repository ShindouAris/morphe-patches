/*
 * Copyright (C) 2026 toidicakhia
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
// Keeps the screen on while Locket is open.

package org.shindouaris.patches.locket.camera

import org.shindouaris.patches.locket.LocketCategories
import org.shindouaris.patches.locket.locketActivityHookPatch
import org.shindouaris.patches.locket.locketConfigConstantsPatch

@Suppress("unused")
val locketKeepScreenAwakePatch = locketActivityHookPatch(name = "Keep screen awake",
    description = "Keeps the screen on while Locket is open. A Locket Extra switch can turn it off.",
    category = LocketCategories.CAMERA, markMethod = "markKeepScreenAwakePatchApplied",
    helperClass = "Lorg/shindouaris/extension/locket/camera/LocketKeepAwake;",
    extraDependencies = listOf(locketConfigConstantsPatch))
