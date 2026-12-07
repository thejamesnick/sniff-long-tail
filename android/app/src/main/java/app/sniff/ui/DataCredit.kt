package app.sniff.ui

import app.sniff.R
import app.sniff.data.Gecko
import app.sniff.ui.screens.openUrl
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/*
 * CoinGecko attribution (their brand guide, brand.coingecko.com): the official logo, unchanged, next to a line we write
 * ourselves ("On-chain data powered by"), linking to CoinGecko. Never "partner" / "official" / "endorsed".
 * The logos are from their brand kit (CG-GT Logos.zip): CG-Lockup (white wordmark) and GT-Lockup (white "gecko"),
 * both made for dark backgrounds. Builds without the proxy use free GeckoTerminal data, so they show that logo.
 */

private const val CG_URL = "https://www.coingecko.com/en/api?utm_source=sniff&utm_medium=referral"
private const val GT_URL = "https://www.geckoterminal.com/?utm_source=sniff&utm_medium=referral"

@Composable
private fun lockup() = painterResource(if (Gecko.viaCoinGecko) R.drawable.cg_lockup else R.drawable.gt_lockup)

private val lockupName get() = if (Gecko.viaCoinGecko) "CoinGecko" else "GeckoTerminal"

/** "On-chain data powered by [logo]". Tap opens CoinGecko (or GeckoTerminal). */
@Composable
fun DataCredit(modifier: Modifier = Modifier, label: String = "Data powered by", logoHeight: Dp = 14.dp) {
    val ctx = LocalContext.current
    Row(
        modifier.clickable(role = Role.Button, onClickLabel = "Open $lockupName") { openUrl(ctx, if (Gecko.viaCoinGecko) CG_URL else GT_URL) }
            .heightIn(min = 32.dp).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = Sniff.Dim)
        Spacer(Modifier.width(6.dp))
        // Aspect ratio of the official files: CG 1000×219, GT 2003×381.
        Image(lockup(), lockupName, Modifier.height(logoHeight).aspectRatio(if (Gecko.viaCoinGecko) 1000f / 219f else 2003f / 381f))
    }
}
