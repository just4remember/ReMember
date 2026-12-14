package dev.chaik.remember.feature.games.raskobki

import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Surface
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation3.runtime.NavKey
import dev.chaik.remember.R
import dev.chaik.remember.appContainer
import dev.chaik.remember.core.raskobki.RaskobkiAccount
import dev.chaik.remember.core.raskobki.RaskobkiApiException
import dev.chaik.remember.core.raskobki.RaskobkiRepository
import dev.chaik.remember.core.raskobki.raskobkiLongestStreak
import dev.chaik.remember.core.raskobki.parseOobCode
import dev.chaik.remember.core.raskobki.raskobkiStats
import dev.chaik.remember.core.raskobki.raskobkiStreak
import dev.chaik.remember.core.raskobki.raskobkiToday
import dev.chaik.remember.core.settings.LocalAppSettings
import dev.chaik.remember.core.ui.components.ScreenScaffold
import dev.chaik.remember.core.ui.components.StreakFlame
import dev.chaik.remember.feature.settings.appearance.ColorPickerDialog
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

/** Важное предупреждение: оранжевый, красный оставлен для ошибок. */
private val WarningColor = Color(0xFFFF9800)
private val SignOutColor = Color(0xFFA82B31)

@Serializable
data object RaskobkiProfileRoute : NavKey

/** Профиль Ра[скобок]: вход по ссылке из письма или данные аккаунта. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RaskobkiProfileScreen(
    onBack: () -> Unit,
    onOpenAchievements: () -> Unit,
    onOpenExpedition: () -> Unit,
    onEditAvatar: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val repository = LocalContext.current.appContainer.raskobki
    val account by repository.account.collectAsState()

    ScreenScaffold(title = stringResource(R.string.raskobki_account), modifier = modifier, onBack = onBack) { padding ->
        val keyboard = WindowInsets.isImeVisible
        Column(
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                .padding(top = padding.calculateTopPadding())
                .then(if (keyboard) Modifier.imePadding() else Modifier.padding(bottom = padding.calculateBottomPadding()))
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
        ) {
            val current = account
            if (current == null) {
                ProfileCard { SignIn(repository) }
            } else {
                Signed(current, repository, onOpenAchievements, onOpenExpedition, onEditAvatar)
            }
            ProfileHeading(R.string.raskobki_profile_appearance)
            ProfileCard {
                ColorSetting(R.string.raskobki_bracket_color, raskobkiBracketColor(), repository.bracketColor.collectAsState().value != null, repository::setBracketColor)
                HorizontalDivider()
                ColorSetting(R.string.raskobki_answer_color, raskobkiAnswerColor(), repository.answerColor.collectAsState().value != null, repository::setAnswerColor)
                HorizontalDivider()
                RaskobkiColorPreview()
            }
            ProfileHeading(R.string.raskobki_profile_settings)
            ProfileCard { RaskobkiDisplaySection() }
            ProfileHeading(R.string.raskobki_profile_reminders)
            ProfileCard { RaskobkiReminderSection() }
            ProfileHeading(R.string.raskobki_profile_account_data)
            val metrics = LocalContext.current.appContainer.raskobkiMetrics
            val consent by metrics.consent.collectAsState()
            var terms by rememberSaveable { mutableStateOf(false) }
            ProfileCard {
                RaskobkiConsentSection(consent == true, terms, { terms = it }, metrics)
                if (current != null) {
                    HorizontalDivider()
                    AccountActions(repository)
                }
            }
        }
    }
}

@Composable
internal fun ProfileHeading(@StringRes title: Int, modifier: Modifier = Modifier) {
    Text(stringResource(title), modifier, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
}

@Composable
internal fun ProfileSectionLink(@StringRes label: Int, enabled: Boolean = true, onClick: () -> Unit) {
    TextButton(onClick = onClick, enabled = enabled) {
        Text(stringResource(label))
        Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = null, modifier = Modifier.size(18.dp))
    }
}

@Composable
internal fun ProfileCard(padded: Boolean = true, content: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = colors.surfaceContainerLowest,
        border = BorderStroke(1.dp, colors.outlineVariant),
    ) {
        Column(
            Modifier.padding(if (padded) 14.dp else 0.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) { content() }
    }
}

@Composable
private fun SignIn(repository: RaskobkiRepository) {
    val scope = rememberCoroutineScope()
    var pending by remember { mutableStateOf(repository.pendingEmail) }
    var email by rememberSaveable { mutableStateOf(repository.pendingEmail.orEmpty()) }
    var link by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<Int?>(null) }

    fun send() {
        val address = email.trim()
        busy = true
        error = null
        scope.launch {
            try {
                repository.sendSignInMail(address)
                pending = address
            } catch (failure: Exception) {
                error = errorText(failure)
            }
            busy = false
        }
    }

    fun signIn(address: String) {
        val code = parseOobCode(link)
        if (code == null) {
            error = R.string.raskobki_not_a_link
            return
        }
        busy = true
        error = null
        scope.launch {
            try {
                repository.signIn(address, code)
            } catch (failure: Exception) {
                error = errorText(failure)
            }
            busy = false
        }
    }

    val sentTo = pending
    if (sentTo == null) {
        Text(stringResource(R.string.raskobki_login_intro))
        OutlinedTextField(
            value = email,
            onValueChange = { email = it },
            label = { Text(stringResource(R.string.raskobki_email)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
            modifier = Modifier.fillMaxWidth(),
        )
        Button(onClick = ::send, enabled = !busy && email.contains('@'), modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.raskobki_send_mail))
        }
        Text(
            stringResource(R.string.raskobki_login_google),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
        )
    } else {
        Text(stringResource(R.string.raskobki_mail_sent, sentTo), fontWeight = FontWeight.Bold)
        Step(1, R.string.raskobki_step_1)
        Step(2, R.string.raskobki_step_2)
        Step(3, R.string.raskobki_step_3)
        Text(
            stringResource(R.string.raskobki_step_warning),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier
                .fillMaxWidth()
                .background(WarningColor.copy(alpha = 0.22f), RoundedCornerShape(14.dp))
                .padding(12.dp),
        )
        OutlinedTextField(
            value = link,
            onValueChange = { link = it },
            label = { Text(stringResource(R.string.raskobki_link_label)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            modifier = Modifier.fillMaxWidth(),
        )
        Button(onClick = { signIn(sentTo) }, enabled = !busy && link.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.raskobki_sign_in))
        }
        Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
            TextButton(onClick = ::send, enabled = !busy) { Text(stringResource(R.string.raskobki_send_again)) }
            TextButton(
                onClick = {
                    repository.pendingEmail = null
                    pending = null
                    error = null
                },
                enabled = !busy,
            ) { Text(stringResource(R.string.raskobki_change_email)) }
        }
    }
    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.onSurface)
    error?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error) }
}

/** Цвет отдельно от акцента: кружок открывает выбор, «Сбросить» возвращает цвет темы. */
@Composable
private fun ColorSetting(@StringRes title: Int, color: Color, custom: Boolean, onPick: (Long?) -> Unit) {
    var picking by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(title), modifier = Modifier.weight(1f))
        Box(
            Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(color)
                .clickable(onClickLabel = stringResource(title)) { picking = true },
        )
    }
    if (picking) {
        ColorPickerDialog(
            initial = color.toArgb().toLong() and 0xFFFFFFFFL,
            title = stringResource(title),
            onPick = {
                onPick(it)
                picking = false
            },
            onDismiss = { picking = false },
            resetAction = if (custom) {
                {
                    TextButton(onClick = {
                        onPick(null)
                        picking = false
                    }) { Text(stringResource(R.string.raskobki_color_reset)) }
                }
            } else null,
        )
    }
}

@Composable
private fun Step(number: Int, @StringRes text: Int) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.size(28.dp).background(MaterialTheme.colorScheme.surfaceContainerHighest, CircleShape),
        ) {
            Text(number.toString(), fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
        }
        Text(stringResource(text), modifier = Modifier.weight(1f))
    }
}

@Composable
private fun Signed(
    account: RaskobkiAccount,
    repository: RaskobkiRepository,
    onOpenAchievements: () -> Unit,
    onOpenExpedition: () -> Unit,
    onEditAvatar: () -> Unit,
) {
    val progress by repository.progress.collectAsState()
    val catalog by repository.catalog.collectAsState()
    val extraProgress by repository.releaseProgress.collectAsState()
    val today = raskobkiToday()
    val streak = remember(progress, today, catalog) { raskobkiStreak(progress, today, catalog.skippedDays).size }
    val longest = remember(progress, catalog) { raskobkiLongestStreak(progress, catalog.skippedDays) }
    val stats = remember(progress, extraProgress) { raskobkiStats(progress.values + extraProgress.values) }

    ProfileCard(padded = false) {
        Row(
            Modifier.fillMaxWidth().height(IntrinsicSize.Min),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RaskobkiAvatar(
                account, 92,
                modifier = Modifier.width(92.dp).heightIn(min = 92.dp).fillMaxHeight(),
                shape = RoundedCornerShape(topStart = 18.dp, bottomStart = 18.dp),
                squareBackground = true,
            )
            Column(Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 10.dp)) {
                Text(
                    account.name ?: stringResource(R.string.raskobki_no_name),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    account.email,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            FilledTonalIconButton(onClick = onEditAvatar, modifier = Modifier.padding(end = 8.dp)) {
                Icon(Icons.Outlined.Edit, contentDescription = stringResource(R.string.raskobki_profile_edit))
            }
        }
    }
    ProfileCard {
        if (LocalAppSettings.current.raskobkiStreak) {
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ProfileStreak(R.string.raskobki_profile_current_streak, streak, Modifier.weight(1f))
                VerticalDivider()
                ProfileStreak(R.string.raskobki_profile_longest_streak, longest, Modifier.weight(1f), secondary = true)
            }
            HorizontalDivider()
        }
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ProfileStat(progress.values.count { it.c } + extraProgress.values.count { it.c },
                R.string.raskobki_profile_finds, Modifier.weight(1f))
            VerticalDivider()
            ProfileStat(stats.average, R.string.raskobki_average_score, Modifier.weight(1f))
            VerticalDivider()
            ProfileStat(stats.best, R.string.raskobki_profile_record, Modifier.weight(1f))
        }
    }
    RaskobkiRecentAchievements(repository, account.uid, onOpenAchievements)
    Row(verticalAlignment = Alignment.CenterVertically) {
        ProfileHeading(R.string.raskobki_profile_friends, Modifier.weight(1f))
        ProfileSectionLink(R.string.raskobki_profile_all_friends, onClick = onOpenExpedition)
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        repeat(5) {
            ProfileCard(padded = false) {
                Row(
                    Modifier.padding(horizontal = 10.dp, vertical = 11.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(34.dp).background(MaterialTheme.colorScheme.surfaceContainerHigh, CircleShape))
                    Box(
                        Modifier.size(width = 100.dp, height = 8.dp)
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(4.dp)),
                    )
                }
            }
        }
        Text(
            stringResource(R.string.raskobki_profile_friends_unavailable),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ProfileStreak(@StringRes title: Int, days: Int, modifier: Modifier, secondary: Boolean = false) {
    Column(modifier) {
        Text(
            stringResource(title),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (secondary) FontWeight.Medium else FontWeight.Bold,
            color = if (secondary) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
        )
        StreakFlame(
            days,
            suffix = pluralStringResource(R.plurals.raskobki_profile_days, days),
            secondary = secondary,
        )
    }
}

@Composable
private fun ProfileStat(value: Int, @StringRes label: Int, modifier: Modifier) {
    Column(modifier) {
        Text(value.toString(), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Text(stringResource(label), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun AccountActions(repository: RaskobkiRepository) {
    val context = LocalContext.current
    var confirm by rememberSaveable { mutableStateOf(false) }
    val linkLabelStyle = MaterialTheme.typography.bodySmall
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min),
    ) {
        val padding = PaddingValues(horizontal = 7.dp, vertical = 4.dp)
        OutlinedButton(onClick = { openRaskobkiSite(context) }, modifier = Modifier.weight(1f).fillMaxHeight(), contentPadding = padding) {
            Text("[ ]", color = raskobkiBracketColor(), fontWeight = FontWeight.Bold)
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.raskobki_open_site), style = linkLabelStyle)
        }
        OutlinedButton(onClick = { openRaskobkiLink(context, RASKOBKI_PATREON) }, modifier = Modifier.weight(1f).fillMaxHeight(), contentPadding = padding) {
            Icon(painterResource(R.drawable.ic_raskobki_patreon), null, Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text("Patreon", style = linkLabelStyle)
        }
        OutlinedButton(onClick = { openRaskobkiLink(context, RASKOBKI_BOOSTY) }, modifier = Modifier.weight(1f).fillMaxHeight(), contentPadding = padding) {
            Icon(painterResource(R.drawable.ic_raskobki_boosty), null, Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text("Boosty", style = linkLabelStyle)
        }
    }
    SignOutButton(onClick = { confirm = true }, modifier = Modifier.fillMaxWidth())
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text(stringResource(R.string.raskobki_sign_out)) },
            text = { Text(stringResource(R.string.raskobki_sign_out_text)) },
            confirmButton = {
                SignOutButton(onClick = {
                    confirm = false
                    repository.signOut()
                })
            },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

@Composable
private fun SignOutButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Button(
        onClick = onClick,
        modifier = modifier,
        colors = ButtonDefaults.buttonColors(containerColor = SignOutColor, contentColor = Color.White),
    ) { Text(stringResource(R.string.raskobki_sign_out)) }
}

/** Аватар аккаунта. Пока изображение недоступно, показывает первую букву имени или почты. */
@Composable
internal fun RaskobkiAvatar(
    account: RaskobkiAccount,
    size: Int,
    modifier: Modifier = Modifier.size(size.dp),
    shape: Shape = CircleShape,
    squareBackground: Boolean = false,
) {
    val png = rememberRaskobkiAvatar(account.avatar, squareBackground)
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier.background(MaterialTheme.colorScheme.surfaceContainerHighest, shape),
    ) {
        if (png != null) RaskobkiAvatarImage(
            png,
            Modifier.matchParentSize(),
            shape = shape,
            contentScale = ContentScale.Crop,
        ) else Text(
            (account.name ?: account.email).take(1).uppercase(),
            color = MaterialTheme.colorScheme.onSurface,
            fontWeight = FontWeight.Bold,
            fontSize = (size * 0.45f).sp,
        )
    }
}

@StringRes
private fun errorText(failure: Exception): Int {
    val api = failure as? RaskobkiApiException ?: return R.string.raskobki_error_network
    return when {
        api.message.orEmpty().contains("OOB_CODE") -> R.string.raskobki_error_link
        api.message.orEmpty().contains("EMAIL") -> R.string.raskobki_error_email
        api.code == 403 || api.message.orEmpty().contains("OPERATION_NOT_ALLOWED") -> R.string.raskobki_error_blocked
        else -> R.string.raskobki_error_network
    }
}
