package xyz.navinda.ceylonnews.ui.licenses

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import xyz.navinda.ceylonnews.R
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.components.CnContentColumn
import xyz.navinda.ceylonnews.designsystem.components.CnIconButton
import xyz.navinda.ceylonnews.designsystem.components.CnSectionTitle
import xyz.navinda.ceylonnews.designsystem.components.CnSettingsCard
import xyz.navinda.ceylonnews.designsystem.components.CnText
import xyz.navinda.ceylonnews.designsystem.components.cnHazeSource
import xyz.navinda.ceylonnews.designsystem.icons.PhosphorIcons
import xyz.navinda.ceylonnews.designsystem.tokens.CnSpacing
import xyz.navinda.ceylonnews.designsystem.tokens.CnType
import xyz.navinda.ceylonnews.designsystem.tokens.LocalCnInsets
import xyz.navinda.ceylonnews.ui.common.GlassHeader

@Composable
fun LicensesRoute(
    onBack: () -> Unit = {},
    viewModel: LicensesViewModel = hiltViewModel()
) {
    val licenses by viewModel.licenses.collectAsStateWithLifecycle()
    LicensesScreen(licenses = licenses, onBack = onBack)
}

/** The bundled third-party licence texts, one card per licence. */
@Composable
fun LicensesScreen(
    licenses: List<LicenseDocument>,
    modifier: Modifier = Modifier,
    onBack: () -> Unit = {}
) {
    val palette = LocalCnColors.current
    val insets = LocalCnInsets.current
    var headerHeight by rememberSaveable { mutableIntStateOf(0) }
    Box(modifier = modifier.fillMaxSize()) {
        CnContentColumn {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .cnHazeSource(),
                contentPadding = PaddingValues(
                    top = headerHeight.dp + CnSpacing.md,
                    bottom = insets.bodyBottom
                )
            ) {
                items(items = licenses, key = { it.title }) { license ->
                    Column(
                        modifier = Modifier.padding(
                            horizontal = CnSpacing.containerPadding,
                            vertical = CnSpacing.sm
                        )
                    ) {
                        CnSectionTitle(text = license.title)
                        CnSettingsCard {
                            CnText(
                                text = reflowLicense(license.body),
                                style = CnType.paragraph,
                                color = palette.textSecondary,
                                textAlign = TextAlign.Start,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = CnSpacing.md)
                            )
                        }
                    }
                }
            }
        }
        GlassHeader(onHeight = { headerHeight = it }) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CnIconButton(
                    icon = PhosphorIcons.arrowLeft,
                    contentDescription = stringResource(R.string.article_back),
                    onClick = onBack,
                    tint = palette.textMain,
                    autoMirror = true
                )
                Spacer(modifier = Modifier.width(CnSpacing.sm))
                CnText(
                    text = stringResource(R.string.licenses_title),
                    style = CnType.h1,
                    color = palette.textMain,
                    heading = true
                )
            }
        }
    }
}
