package org.shindouaris.patches.locket.camera

import org.shindouaris.patches.locket.LocketCategories
import org.shindouaris.patches.locket.locketMarkerPatch

@Suppress("unused")
val locketMotionPhotoStillPatch = locketMarkerPatch(
    name = "Upload motion photos as still photos",
    description = "Optional toggle that always sends the still picture of a gallery motion (live) photo, never " +
        "its video. It turns off \"Upload motion photos as videos\".",
    category = LocketCategories.CAMERA,
    markMethod = "markMotionPhotoStillPatchApplied",
    default = true,
    extraDependencies = listOf(locketVideoUploadPatch),
)
