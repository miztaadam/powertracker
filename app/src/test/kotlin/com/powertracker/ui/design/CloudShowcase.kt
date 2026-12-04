package com.powertracker.ui.design

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.powertracker.data.AppSettings
import com.powertracker.ui.cloud.CodeScreenContent
import com.powertracker.ui.plan.CloudSectionUi
import com.powertracker.ui.plan.SettingsContent

/*
 * The cloud backup (1.31): the code screen at a first launch, and Settings' Cloud backup section. A fixed code and a
 * fixed last backup, so two runs draw the same pictures, as the web's shots have them (web-cloud-code, web-settings-cloud).
 */

/** A code made of the code alphabet's letters, fixed for the pictures: the web shots' own. */
internal const val SHOWCASE_CODE = "7KQ4M2XD9PNA3HVEW8TN5RB6C"

/**
 * The code screen over Today, as at a first launch. Its real content, in a stand-in for its dialog window (which this
 * capture cannot see): centred under a scrim.
 */
@Composable
fun CloudCodeShowcase() {
    Box(Modifier.fillMaxSize()) {
        TodayStartShowcase()
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.32f)))
        CodeScreenContent(
            SHOWCASE_CODE, takenOver = false, onSave = {}, onSaved = {}, onRestore = {},
            modifier = Modifier.align(Alignment.Center).padding(horizontal = 16.dp),
        )
    }
}

/** Settings, scrolled by [scroll] to its Cloud backup section: backed up at 08:15 the same morning. */
@Composable
fun SettingsCloudShowcase(scroll: ScrollState) {
    SettingsContent(
        AppSettings(changePlates = true),
        onUpdate = {}, onExport = {}, onRestore = {}, onBack = {},
        onInjury = { _, _ -> },
        cloud = CloudSectionUi(statusLine = "Last saved today, 08:15"),
        scroll = scroll,
    )
}
