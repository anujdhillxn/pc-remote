package com.saambha.watch

import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import androidx.wear.watchface.complications.data.ComplicationData
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.MonochromaticImage
import androidx.wear.watchface.complications.data.MonochromaticImageComplicationData
import androidx.wear.watchface.complications.data.PlainComplicationText
import androidx.wear.watchface.complications.datasource.ComplicationRequest
import androidx.wear.watchface.complications.datasource.SuspendingComplicationDataSourceService

/**
 * A complication for the watch face: the mascot listening, in one colour so the watch face tints it
 * with its own, which opens [MainActivity] (which starts listening).
 */
class AskComplicationService : SuspendingComplicationDataSourceService() {

    override suspend fun onComplicationRequest(request: ComplicationRequest) = ask(request.complicationType)

    override fun getPreviewData(type: ComplicationType) = ask(type)

    private fun ask(type: ComplicationType): ComplicationData? {
        if (type != ComplicationType.MONOCHROMATIC_IMAGE) return null
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        return MonochromaticImageComplicationData.Builder(
            MonochromaticImage.Builder(Icon.createWithResource(this, com.saambha.core.R.drawable.ic_listening)).build(),
            PlainComplicationText.Builder("Ask Saambha").build(),
        ).setTapAction(open).build()
    }
}
