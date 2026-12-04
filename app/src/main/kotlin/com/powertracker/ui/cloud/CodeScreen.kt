package com.powertracker.ui.cloud

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.powertracker.domain.cloud.RecoveryCode
import com.powertracker.ui.components.PrimaryButton
import com.powertracker.ui.components.QuietButton
import com.powertracker.ui.components.SecondaryButton
import com.powertracker.ui.theme.Space

/*
 * The cloud backup's code screen (1.31): at the first launch (after the lock, before the guide's decision), at the next
 * launch after another phone took the code over, and from "Show code" on Today and "Show recovery code" in Settings.
 * The words are the web app's own (docs/exec-plans/2026-12-04-cloud-backup.md, "Global Constraints").
 */

const val CODE_TITLE = "Your cloud backup is on"
const val CODE_BODY = "Grit backs up your log, locked with this code. You'll need it on a new phone."
const val TAKEN_OVER_LEAD = "Your backup code was used to restore another phone. This phone now backs up with a new code."
const val SAVE_CODE = "Save code…"
const val SAVED_IT = "I've saved it"
const val RESTORE_LINE = "Have a code from another phone?"
const val RESTORE_FROM_IT = "Restore from it"

/**
 * Whether this process has already decided the launch's code screen. Kept in memory on purpose, not in saved state: a
 * rotation or any other recreated activity keeps it (the screen never opens mid-use), and a process Android killed starts
 * without it (a takeover's new code shows at the next real start, as a reload does on the web).
 */
object CloudLaunch {
    @Volatile
    private var decided = false

    /** True once per process: the caller decides the code screen. */
    @Synchronized
    fun claim(): Boolean = !decided.also { decided = true }

    /** A new process, for tests. */
    @Synchronized
    fun reset() {
        decided = false
    }
}

/** What the share sheet is given: "My Grit backup code: GRIT-…". */
fun shareText(code: String): String = "My Grit backup code: ${RecoveryCode.display(code)}"

/** "GRIT-7KQ4M-2XD9P-" and "NA3HV-EW8TN-5RB6C": the shown code cut after its third dash. */
fun codeHalves(code: String): List<String> {
    val shown = RecoveryCode.display(code)
    val cut = shown.indexOf('-', shown.indexOf('-', shown.indexOf('-') + 1) + 1) + 1
    return listOf(shown.substring(0, cut), shown.substring(cut))
}

/** The share sheet with [code] as plain text: Notes, a password manager, a message to oneself. */
fun shareCodeIntent(code: String): Intent =
    Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, shareText(code)), null)

private fun Context.shareCode(code: String) {
    // A phone with nothing to share to: the code is still on the screen, and selectable.
    try {
        startActivity(shareCodeIntent(code))
    } catch (e: ActivityNotFoundException) {
        Unit
    }
}

/**
 * The code screen in its dialog window. [onDismiss] is Back or a tap outside: the screen was seen, the code not saved.
 * [onRestore], given at launch only, adds the "Restore from it" line.
 */
@Composable
fun CodeScreen(code: String, takenOver: Boolean, onSaved: () -> Unit, onDismiss: () -> Unit, onRestore: (() -> Unit)? = null) {
    val context = LocalContext.current
    Dialog(onDismissRequest = onDismiss) {
        CodeScreenContent(code, takenOver, onSave = { context.shareCode(code) }, onSaved = onSaved, onRestore = onRestore)
    }
}

/** What the code screen's window holds, drawn as an AlertDialog is: also drawn on its own by the screenshots. */
@Composable
fun CodeScreenContent(code: String, takenOver: Boolean, onSave: () -> Unit, onSaved: () -> Unit, onRestore: (() -> Unit)? = null, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        modifier.widthIn(min = 280.dp, max = 560.dp).semantics { paneTitle = CODE_TITLE }.testTag("cloud-code-screen"),
        shape = AlertDialogDefaults.shape,
        color = AlertDialogDefaults.containerColor,
        tonalElevation = AlertDialogDefaults.TonalElevation,
    ) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(Space.m)) {
            Text(
                CODE_TITLE,
                style = MaterialTheme.typography.headlineSmall,
                color = AlertDialogDefaults.titleContentColor,
                modifier = Modifier.semantics { heading() },
            )
            if (takenOver) Text(TAKEN_OVER_LEAD, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurface)
            Text(CODE_BODY, style = MaterialTheme.typography.bodyMedium, color = AlertDialogDefaults.textContentColor)
            // In two halves that each stay whole, as on the web: never one group on a line of its own. Selectable.
            SelectionContainer {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .background(scheme.surfaceContainerLowest, MaterialTheme.shapes.medium)
                        .padding(horizontal = Space.m, vertical = Space.l)
                        .semantics(mergeDescendants = true) { contentDescription = RecoveryCode.display(code) }
                        .testTag("cloud-code"),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    for (half in codeHalves(code)) {
                        Text(half, style = MaterialTheme.typography.titleMedium, fontFamily = FontFamily.Monospace, color = scheme.onSurface, textAlign = TextAlign.Center)
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(top = Space.s),
                horizontalArrangement = Arrangement.spacedBy(Space.s, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SecondaryButton(SAVE_CODE, onSave, compact = true)
                PrimaryButton(SAVED_IT, onSaved, compact = true)
            }
            // Under the buttons, on a line of its own: the way in for someone who already has a backup.
            if (onRestore != null) {
                Column {
                    Text(RESTORE_LINE, style = MaterialTheme.typography.bodyMedium, color = AlertDialogDefaults.textContentColor)
                    QuietButton(RESTORE_FROM_IT, onRestore)
                }
            }
        }
    }
}
