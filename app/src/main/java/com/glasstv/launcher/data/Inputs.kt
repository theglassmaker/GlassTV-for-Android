package com.glasstv.launcher.data

import android.content.Context
import android.content.Intent
import android.media.tv.TvContract
import android.media.tv.TvInputInfo
import android.media.tv.TvInputManager

/** A physical input on a TV: HDMI, composite and the like. */
data class TvInput(val id: String, val label: String, val kind: String)

/**
 * The TV's passthrough inputs, for TVs that have them (a Google TV Streamer
 * has none, so the row simply doesn't appear there).
 */
object Inputs {

    fun list(context: Context): List<TvInput> {
        val manager = context.getSystemService(TvInputManager::class.java) ?: return emptyList()
        return runCatching {
            manager.tvInputList
                .filter { it.isPassthroughInput }
                .map { info ->
                    TvInput(
                        id = info.id,
                        label = info.loadLabel(context)?.toString()?.ifBlank { null } ?: kindName(info.type),
                        kind = kindName(info.type)
                    )
                }
        }.getOrDefault(emptyList())
    }

    fun intent(input: TvInput): Intent =
        Intent(Intent.ACTION_VIEW, TvContract.buildChannelUriForPassthroughInput(input.id))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    private fun kindName(type: Int): String = when (type) {
        TvInputInfo.TYPE_HDMI -> "HDMI"
        TvInputInfo.TYPE_COMPONENT -> "Component"
        TvInputInfo.TYPE_COMPOSITE -> "Composite"
        TvInputInfo.TYPE_DISPLAY_PORT -> "DisplayPort"
        TvInputInfo.TYPE_DVI -> "DVI"
        TvInputInfo.TYPE_VGA -> "VGA"
        TvInputInfo.TYPE_SVIDEO -> "S-Video"
        TvInputInfo.TYPE_SCART -> "SCART"
        else -> "Input"
    }
}
