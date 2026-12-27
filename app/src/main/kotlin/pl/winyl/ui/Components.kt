package pl.winyl.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import pl.winyl.R

/** Ekran bez dolnej nawigacji. Dolny odstęp systemowy dodaje treść, żeby lista mogła się pod nim przewijać. */
@Composable
internal fun FullScreen(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(WinylColors.Background)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)),
        content = content,
    )
}

@Composable
internal fun BackHeader(title: String, onBack: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, top = 4.dp, bottom = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Wstecz")
        }
        Text(
            text = title,
            modifier = Modifier.weight(1f).semantics { heading() },
            style = MaterialTheme.typography.titleLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun ScreenTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        modifier = modifier.semantics { heading() },
        style = MaterialTheme.typography.headlineMedium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
internal fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        modifier = modifier.semantics { heading() },
        style = MaterialTheme.typography.titleLarge,
    )
}

/** Bez opisu dla czytnika ekranu, bo tytuł płyty zawsze stoi obok. */
@Composable
internal fun Cover(url: String?, modifier: Modifier = Modifier, shape: Shape = RoundedCornerShape(4.dp)) {
    AsyncImage(
        model = url,
        contentDescription = null,
        modifier = modifier.clip(shape).background(WinylColors.Active),
        contentScale = ContentScale.Crop,
    )
}

@Composable
internal fun CoverRow(
    coverUrl: String?,
    title: String,
    lines: List<String>,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    coverShape: Shape = RoundedCornerShape(4.dp),
    note: String? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Cover(coverUrl, Modifier.size(64.dp), coverShape)
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            lines.forEach { line ->
                Text(
                    text = line,
                    color = WinylColors.TextSecondary,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (note != null) Text(note, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** Zielony przycisk: najwyżej jeden na ekranie. */
@Composable
internal fun PrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    textStyle: TextStyle = MaterialTheme.typography.labelLarge,
) {
    Button(
        onClick = onClick,
        modifier = modifier.heightIn(min = 48.dp),
        enabled = enabled,
        colors = ButtonDefaults.buttonColors(
            containerColor = WinylColors.Green,
            contentColor = Color.Black,
            disabledContainerColor = WinylColors.Active,
            disabledContentColor = WinylColors.TextSecondary,
        ),
    ) {
        Text(text, style = textStyle, textAlign = TextAlign.Center)
    }
}

@Composable
internal fun NeutralButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
) {
    Button(
        onClick = onClick,
        modifier = modifier.heightIn(min = 48.dp),
        enabled = enabled,
        colors = ButtonDefaults.buttonColors(
            containerColor = WinylColors.Active,
            contentColor = WinylColors.Text,
            disabledContainerColor = WinylColors.Surface,
            disabledContentColor = WinylColors.TextSecondary,
        ),
        contentPadding = contentPadding,
    ) {
        Text(text, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center)
    }
}

@Composable
internal fun QuietButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    textStyle: TextStyle = MaterialTheme.typography.labelLarge,
) {
    TextButton(
        onClick = onClick,
        modifier = modifier.heightIn(min = 48.dp),
        enabled = enabled,
        colors = ButtonDefaults.textButtonColors(
            contentColor = WinylColors.Text,
            disabledContentColor = WinylColors.TextSecondary,
        ),
    ) {
        Text(text, style = textStyle)
    }
}

@Composable
internal fun PlayPauseButton(
    isPaused: Boolean,
    onPause: () -> Unit,
    onResume: () -> Unit,
    size: Dp,
    modifier: Modifier = Modifier,
) {
    if (isPaused) {
        RoundButton(rememberVectorPainter(Icons.Filled.PlayArrow), "Wznów", onResume, size, modifier)
    } else {
        RoundButton(painterResource(R.drawable.ic_pause), "Pauza", onPause, size, modifier)
    }
}

@Composable
internal fun RoundButton(
    icon: Painter,
    description: String,
    onClick: () -> Unit,
    size: Dp,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .size(size)
            .clip(CircleShape)
            .background(WinylColors.Text)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = icon,
            contentDescription = description,
            modifier = Modifier.size(size / 2),
            tint = Color.Black,
        )
    }
}

/** Pasek tylko do odczytu, dlatego bez uchwytu. */
@Composable
internal fun TimeProgress(positionMs: Long, durationMs: Long, modifier: Modifier = Modifier) {
    val fraction = if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(WinylColors.Active)) {
            Box(Modifier.fillMaxWidth(fraction).fillMaxHeight().background(WinylColors.Text))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            listOf(positionMs, durationMs).forEach { ms ->
                Text(timeText(ms), color = WinylColors.TextSecondary, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

@Composable
internal fun LoadingIndicator(modifier: Modifier = Modifier) {
    CircularProgressIndicator(
        modifier = modifier.size(24.dp).semantics { contentDescription = "Ładowanie" },
        color = WinylColors.TextSecondary,
        strokeWidth = 2.dp,
    )
}

/** Stan pusty, podpowiedź albo błąd, opcjonalnie z jedną akcją. */
@Composable
internal fun Message(text: String, modifier: Modifier = Modifier, action: @Composable () -> Unit = {}) {
    Column(
        modifier = modifier.fillMaxWidth().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(text, color = WinylColors.TextSecondary, style = MaterialTheme.typography.bodyLarge)
        action()
    }
}

@Composable
internal fun ProblemMessage(
    problem: Problem,
    login: LoginUi,
    onRetry: () -> Unit,
    onLogin: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (problem == Problem.LoginRequired) {
        Message(problemText(login.problem ?: problem), modifier) { LoginButton(login, onLogin) }
    } else {
        Message(problemText(problem), modifier) { PrimaryButton("Spróbuj ponownie", onRetry) }
    }
}

@Composable
internal fun LoginButton(login: LoginUi, onLogin: () -> Unit, modifier: Modifier = Modifier) {
    PrimaryButton(
        text = if (login.isFinishing) "Kończę logowanie" else "Połącz ze Spotify",
        onClick = onLogin,
        modifier = modifier,
        enabled = !login.isFinishing,
    )
}

@Composable
internal fun ConfirmDialog(
    title: String,
    text: String,
    confirmText: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    dismissText: String = "Anuluj",
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            QuietButton(
                text = confirmText,
                onClick = {
                    onDismiss()
                    onConfirm()
                },
            )
        },
        dismissButton = { QuietButton(dismissText, onDismiss) },
        title = { Text(title, style = MaterialTheme.typography.titleLarge) },
        text = { Text(text, style = MaterialTheme.typography.bodyLarge) },
        containerColor = WinylColors.Active,
        titleContentColor = WinylColors.Text,
        textContentColor = WinylColors.TextSecondary,
    )
}
