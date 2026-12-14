package dev.chaik.remember.feature.games.raskobki

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.svg.SvgDecoder
import dev.chaik.remember.R
import dev.chaik.remember.core.raskobki.RaskobkiPartnership
import java.net.URI
import java.util.Base64

@Composable
internal fun RaskobkiPartnerDetails(
    partner: RaskobkiPartnership,
    description: String = "",
    compact: Boolean = false,
    centered: Boolean = false,
) {
    val context = LocalContext.current
    val logo = remember(partner.logoUrl, context) {
        partner.logoUrl?.let(::partnerLogoData)?.let {
            ImageRequest.Builder(context).data(it).decoderFactory(SvgDecoder.Factory()).build()
        }
    }
    val textAlign = if (centered) TextAlign.Center else TextAlign.Start
    Column(
        Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        horizontalAlignment = if (centered) Alignment.CenterHorizontally else Alignment.Start,
    ) {
        val heading = if (partner.partnerName.isNotBlank()) {
            stringResource(R.string.raskobki_partner_heading, partner.partnerName)
        } else {
            stringResource(R.string.raskobki_partner_release)
        }
        Text(heading, fontWeight = FontWeight.Bold, fontSize = 18.sp, textAlign = textAlign,
            maxLines = if (compact) 1 else Int.MAX_VALUE, overflow = TextOverflow.Ellipsis)
        if (partner.eventName.isNotBlank()) {
            Text(partner.eventName, style = MaterialTheme.typography.titleMedium, textAlign = textAlign,
                maxLines = if (compact) 1 else Int.MAX_VALUE, overflow = TextOverflow.Ellipsis)
        }
        if (description.isNotBlank()) {
            Text(description, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium, textAlign = textAlign,
                maxLines = if (compact) 2 else Int.MAX_VALUE, overflow = TextOverflow.Ellipsis)
        }
        if (logo != null && !compact) {
            AsyncImage(
                model = logo,
                contentDescription = partner.partnerName.takeIf { it.isNotBlank() }
                    ?.let { stringResource(R.string.raskobki_partner_logo, it) },
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxWidth().height(64.dp),
            )
        }
    }
}

private const val PNG_PREFIX = "data:image/png;base64,"
private const val MAX_PNG_BYTES = 256 * 1024

private fun partnerLogoData(url: String): Any? {
    if (url.startsWith(PNG_PREFIX)) {
        val encoded = url.removePrefix(PNG_PREFIX)
        if (encoded.length > ((MAX_PNG_BYTES + 2) / 3) * 4) return null
        return runCatching { Base64.getDecoder().decode(encoded) }.getOrNull()?.takeIf { it.size <= MAX_PNG_BYTES }
    }
    return url.takeIf {
        runCatching { URI(it) }.getOrNull()?.let { uri ->
            uri.scheme == "https" && !uri.host.isNullOrBlank() && uri.userInfo == null
        } == true
    }
}
