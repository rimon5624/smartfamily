@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.rimon.smartfamily.ui.screens

import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.platform.testTag
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.rimon.smartfamily.R
import com.rimon.smartfamily.model.AppModule
import com.rimon.smartfamily.ui.AppViewModel
import com.rimon.smartfamily.ui.components.ModuleBadge

private const val STEPS = 4

@Composable
fun OnboardingScreen(vm: AppViewModel) {
    // Steps: 0 language · 1 a new family, joining, or a child's device · 2 name · then 3/4 = family name + areas, or 3 = join.
    // A child's device (3.2) goes straight to the parent's code: no name, no email.
    var step by rememberSaveable { mutableIntStateOf(0) }
    var joining by rememberSaveable { mutableStateOf(false) }
    var child by rememberSaveable { mutableStateOf(false) }
    val saved by vm.settings.collectAsStateWithLifecycle()
    // continue a joining that was already started when the app was closed
    var looked by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(saved != null) {
        val st = saved ?: return@LaunchedEffect
        if (looked) return@LaunchedEffect
        looked = true
        if (st.childDevice && vm.isSignedIn) { child = true; step = 2 }
        else if (st.pendingEmail.isNotBlank()) { joining = true; step = 3 }
    }
    var name by rememberSaveable { mutableStateOf("") }
    val defaultFamily = stringResource(R.string.onb_family_default)
    var familyName by rememberSaveable { mutableStateOf("") }
    // areas chosen at the start (2.1.2: by area, with the same names the app uses)
    var areasCsv by rememberSaveable { mutableStateOf("food,calendar,tasks,family") }
    val areas = areasCsv.split(',').filter { it.isNotBlank() }.toSet()
    val total = if (child) 3 else if (joining) 4 else 5

    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .systemBarsPadding()
            .imePadding()
            .padding(24.dp)
    ) {
        LinearProgressIndicator(
            progress = { (step + 1f) / total },
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)),
        )
        Text(
            stringResource(R.string.onb_step, step + 1, total),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp),
        )
        Spacer(Modifier.height(16.dp))

        AnimatedContent(
            targetState = step,
            transitionSpec = {
                (slideInHorizontally { it / 3 } + fadeIn()) togetherWith (slideOutHorizontally { -it / 3 } + fadeOut())
            },
            modifier = Modifier.weight(1f),
            label = "onboarding",
        ) { s ->
            when {
                s == 0 -> LanguageStep(onPick = { vm.chooseLanguage(it); step = 1 })
                child && s == 2 -> JoinPanel(true, "")
                s == 2 -> TextStep(
                    title = stringResource(R.string.onb_name_title),
                    body = null,
                    hint = stringResource(R.string.onb_name_hint),
                    value = name,
                    onValue = { name = it },
                )
                s == 1 -> ChoiceStep(
                    onNew = { child = false; joining = false; if (familyName.isEmpty()) familyName = defaultFamily; step = 2 },
                    onJoin = { child = false; joining = true; step = 2 },
                    onChild = { child = true; joining = false; step = 2 },
                )
                joining -> JoinPanel(false, name)
                s == 3 -> TextStep(
                    title = stringResource(R.string.onb_family_title),
                    body = stringResource(R.string.onb_family_body),
                    hint = stringResource(R.string.onb_family_hint),
                    value = familyName,
                    onValue = { familyName = it },
                )
                else -> AreasStep(areas) { key, on -> areasCsv = (if (on) areas + key else areas - key).joinToString(",") }
            }
        }

        if (step > 0) {
            androidx.compose.foundation.layout.FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = { step-- }) { Text(stringResource(R.string.back)) }
                // the choice step and the join step have their own buttons
                if (step != 1 && !(joining && step == 3) && !child) {
                    val canGo = when (step) {
                        2 -> name.isNotBlank()
                        3 -> familyName.isNotBlank()
                        else -> true
                    }
                    val last = step == 4
                    Button(
                        enabled = canGo,
                        onClick = {
                            if (!last) step++
                            else vm.finishOnboarding(
                                name, familyName,
                                areas.mapNotNull { com.rimon.smartfamily.model.Hub.byKey(it) }.flatMap { it.features }.toSet(),
                            )
                        },
                    ) { Text(stringResource(if (!last) R.string.next else R.string.onb_finish)) }
                }
            }
        }
    }
}

/** New family, or join the family someone already created (the usual case for the second parent). */
@Composable
private fun ChoiceStep(onNew: () -> Unit, onJoin: () -> Unit, onChild: () -> Unit) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.onb_choice_title), style = MaterialTheme.typography.headlineMedium)
        Card(onClick = onJoin, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
            Column(Modifier.fillMaxWidth().padding(18.dp)) {
                Text(stringResource(R.string.onb_join_title), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.onb_join_body), style = MaterialTheme.typography.bodyMedium)
            }
        }
        Card(onClick = onChild, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer), modifier = Modifier.testTag("onb_child")) {
            Column(Modifier.fillMaxWidth().padding(18.dp)) {
                Text(stringResource(R.string.onb_child_title), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.onb_child_body), style = MaterialTheme.typography.bodyMedium)
            }
        }
        Card(onClick = onNew, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
            Column(Modifier.fillMaxWidth().padding(18.dp)) {
                Text(stringResource(R.string.onb_new_title), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.onb_new_body), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

/** The areas to start with; everything can be changed later in Settings → Features. */
@Composable
private fun AreasStep(chosen: Set<String>, onToggle: (String, Boolean) -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.onb_modules_title), style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(8.dp))
        Text(stringResource(R.string.onb_modules_body), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(12.dp))
        androidx.compose.foundation.lazy.LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(com.rimon.smartfamily.model.Hub.entries.size) { i ->
                val h = com.rimon.smartfamily.model.Hub.entries[i]
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow), onClick = { onToggle(h.key, h.key !in chosen) }) {
                    Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Icon(navIcon(h.key), null)
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(h.title), style = MaterialTheme.typography.titleSmall)
                            Text(h.sections.map { stringResource(it.title) }.distinct().joinToString(" · "), style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(checked = h.key in chosen, onCheckedChange = { onToggle(h.key, it) })
                    }
                }
            }
        }
    }
}

@Composable
private fun LanguageStep(onPick: (String) -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
        Spacer(Modifier.height(24.dp))
        Box(
            Modifier
                .size(112.dp)
                .clip(RoundedCornerShape(36.dp))
                .background(
                    Brush.linearGradient(
                        listOf(MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.tertiary)
                    )
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Outlined.Home, null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(56.dp))
        }
        Spacer(Modifier.height(28.dp))
        Text(
            stringResource(R.string.onb_welcome_title),
            style = MaterialTheme.typography.headlineMedium,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(12.dp))
        Text(
            stringResource(R.string.onb_welcome_body),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(40.dp))
        Text(stringResource(R.string.onb_choose_language), style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(16.dp))
        Button(onClick = { onPick("he") }, modifier = Modifier.fillMaxWidth().height(56.dp)) {
            Text(stringResource(R.string.lang_he), style = MaterialTheme.typography.titleMedium)
        }
        Spacer(Modifier.height(12.dp))
        OutlinedButton(onClick = { onPick("en") }, modifier = Modifier.fillMaxWidth().height(56.dp)) {
            Text(stringResource(R.string.lang_en), style = MaterialTheme.typography.titleMedium)
        }
    }
}

@Composable
private fun TextStep(title: String, body: String?, hint: String, value: String, onValue: (String) -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Spacer(Modifier.height(24.dp))
        Text(title, style = MaterialTheme.typography.headlineMedium)
        if (body != null) {
            Spacer(Modifier.height(8.dp))
            Text(body, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(24.dp))
        OutlinedTextField(
            value = value,
            onValueChange = onValue,
            label = { Text(hint) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/* the old per-module step was replaced by AreasStep (2.1.2) */
