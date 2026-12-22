package com.saambha.watch

import androidx.wear.protolayout.ActionBuilders
import androidx.wear.protolayout.DimensionBuilders.dp
import androidx.wear.protolayout.DimensionBuilders.expand
import androidx.wear.protolayout.LayoutElementBuilders
import androidx.wear.protolayout.ModifiersBuilders
import androidx.wear.protolayout.ResourceBuilders
import androidx.wear.protolayout.TimelineBuilders
import androidx.wear.protolayout.material3.icon
import androidx.wear.protolayout.material3.iconButton
import androidx.wear.protolayout.material3.materialScope
import androidx.wear.protolayout.material3.text
import androidx.wear.protolayout.types.layoutString
import androidx.wear.tiles.RequestBuilders
import androidx.wear.tiles.TileBuilders
import androidx.wear.tiles.TileService
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

/** A tile with one big button, the mascot listening, that opens [MainActivity] (which starts listening). */
class SaambhaTileService : TileService() {

    override fun onTileRequest(requestParams: RequestBuilders.TileRequest): ListenableFuture<TileBuilders.Tile> {
        val launch = ActionBuilders.LaunchAction.Builder()
            .setAndroidActivity(
                ActionBuilders.AndroidActivity.Builder()
                    .setPackageName(packageName)
                    .setClassName(MainActivity::class.java.name)
                    .build()
            )
            .build()

        // In the watch face's colours where the watch has them (Wear OS 6), Material's own elsewhere.
        val root = materialScope(this, requestParams.deviceConfiguration) {
            LayoutElementBuilders.Box.Builder()
                .setWidth(expand())
                .setHeight(expand())
                .addContent(
                    LayoutElementBuilders.Column.Builder()
                        .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
                        .addContent(
                            iconButton(
                                onClick = ModifiersBuilders.Clickable.Builder().setId("ask").setOnClick(launch).build(),
                                iconContent = { icon(MASCOT_ID, width = dp(56f), height = dp(56f)) },
                                width = dp(BUTTON_DP),
                                height = dp(BUTTON_DP),
                            )
                        )
                        .addContent(LayoutElementBuilders.Spacer.Builder().setHeight(dp(10f)).build())
                        .addContent(text("Ask Saambha".layoutString))
                        .build()
                )
                .build()
        }

        return Futures.immediateFuture(
            TileBuilders.Tile.Builder()
                .setResourcesVersion(RESOURCES_VERSION)
                .setTileTimeline(TimelineBuilders.Timeline.fromLayoutElement(root))
                .build()
        )
    }

    override fun onTileResourcesRequest(
        requestParams: RequestBuilders.ResourcesRequest
    ): ListenableFuture<ResourceBuilders.Resources> =
        Futures.immediateFuture(
            ResourceBuilders.Resources.Builder()
                .setVersion(RESOURCES_VERSION)
                .addIdToImageMapping(
                    MASCOT_ID,
                    ResourceBuilders.ImageResource.Builder()
                        .setAndroidResourceByResId(
                            ResourceBuilders.AndroidImageResourceByResId.Builder()
                                .setResourceId(com.saambha.core.R.drawable.ic_listening)
                                .build()
                        )
                        .build()
                )
                .build()
        )

    private companion object {
        const val RESOURCES_VERSION = "2"
        const val MASCOT_ID = "mascot"
        const val BUTTON_DP = 96f
    }
}
