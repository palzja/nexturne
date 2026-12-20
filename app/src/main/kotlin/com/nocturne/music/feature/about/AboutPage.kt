package com.nocturne.music.feature.about

import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.Canvas as ComposeCanvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.nocturne.music.BuildConfig
import com.nocturne.music.R
import com.nocturne.music.core.feature.SettingsScope
import com.nocturne.music.ui.components.NocturneMark
import com.nocturne.music.ui.components.drawNocturneMark
import com.nocturne.music.ui.nav.Route
import com.nocturne.music.ui.settings.SettingsSection
import com.nocturne.music.ui.theme.Au

/**
 * "Tentang" (spec settings.md 6.10): header, the upstream author's credit line, and a last row for the open-source
 * licences.
 */
internal object AboutPage {
    @Composable
    fun Content(scope: SettingsScope) {
        val c = Au.colors
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = scope.screen.bottomPadding.calculateBottomPadding())) {
            com.nocturne.music.ui.settings.SettingsHeaderFirst()
            // header card: the bare 64 dp mark (white on dark, dark ink on light), "Nocturne Music" at the page-title size, the version line (16 dp under
            // the bar, as measured on the old page)
            Row(
                Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp).fillMaxWidth().clip(com.nocturne.music.ui.settings.SettingsCardShape).background(c.surface).padding(20.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ComposeCanvas(Modifier.size(64.dp)) { drawNocturneMark(NocturneMark.forPage(c.dark)) }
                Spacer(Modifier.width(16.dp))
                Column {
                    Text("Nocturne Music", style = Au.type.display.copy(fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight.Bold), color = c.text)
                    Text(
                        stringResource(R.string.look_version_line, BuildConfig.VERSION_NAME) + if (BuildConfig.DEBUG) "  \u00B7  debug" else "",
                        style = com.nocturne.music.ui.settings.rowSubStyle(),
                        color = c.muted,
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
            // the upstream author's credit: GPL-3.0 asks for the attribution, not for his name, picture or wallet
            Text(
                stringResource(R.string.look_credit),
                style = Au.type.caption.copy(fontWeight = FontWeight.Normal),
                color = c.faint,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
            Spacer(Modifier.height(20.dp))
            // the open-source licences (docs/LICENCES-AUDIT.md): one quiet row under everything else
            SettingsSection(null) {
                com.nocturne.music.ui.settings.SettingsRow(stringResource(R.string.look_licences), onClick = { scope.screen.open(Route.Settings(AboutFeature.LICENCES_PAGE)) })
            }
            Spacer(Modifier.height(48.dp))
        }
    }
}
