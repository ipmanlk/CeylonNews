package xyz.navinda.ceylonnews.widget

import android.content.Context
import android.content.res.Configuration
import android.widget.RemoteViews
import androidx.compose.ui.graphics.toArgb
import xyz.navinda.ceylonnews.R
import xyz.navinda.ceylonnews.designsystem.tokens.CnColors

/** Applies the same light or dark design tokens to a RemoteViews tree. */
fun RemoteViews.applyWidgetPalette(context: Context) {
    val night = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
        Configuration.UI_MODE_NIGHT_YES
    val palette = if (night) CnColors.Dark else CnColors.Light
    setInt(R.id.widget_root, "setBackgroundColor", palette.card.toArgb())
    setTextColor(R.id.widget_header, palette.textMain.toArgb())
    setTextColor(R.id.widget_empty, palette.textSecondary.toArgb())
    setTextColor(R.id.widget_item_title, palette.textMain.toArgb())
    setTextColor(R.id.widget_item_meta, palette.textSecondary.toArgb())
    setInt(R.id.widget_item_divider, "setBackgroundColor", palette.border.toArgb())
}
