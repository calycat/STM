package com.soundsthatmatter.stm

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract
import android.provider.Settings as SystemSettings
import android.text.format.DateUtils
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import java.util.UUID

class MainActivity : ComponentActivity() {
    private var listenerOn by mutableStateOf(false)
    private var phoneStateOn by mutableStateOf(true)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val store = Store.get(this)
        setContent {
            StmTheme { App(store, listenerOn, phoneStateOn) { refreshAccess() } }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshAccess()
    }

    private fun refreshAccess() {
        listenerOn = NotificationManagerCompat.getEnabledListenerPackages(this).contains(packageName)
        phoneStateOn = checkSelfPermission(android.Manifest.permission.READ_PHONE_STATE) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
    }
}

@Composable
private fun StmTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val ctx = LocalContext.current
    val colors = when {
        Build.VERSION.SDK_INT >= 31 -> if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        dark -> darkColorScheme()
        else -> lightColorScheme()
    }
    MaterialTheme(colorScheme = colors, content = content)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun App(store: Store, listenerOn: Boolean, phoneStateOn: Boolean, onAccessChanged: () -> Unit) {
    val ctx = LocalContext.current
    val askPhoneState = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        onAccessChanged()
    }
    val people by store.people.collectAsState()
    val settings by store.settings.collectAsState()
    val log by store.log.collectAsState()
    val nags by store.nags.collectAsState()
    var tab by remember { mutableIntStateOf(0) }
    var editing by remember { mutableStateOf<Person?>(null) }
    /** A sender name from the Activity tab being attached to the list. */
    var linking by remember { mutableStateOf<String?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        if (settings.saltyTitle) "Shit That Matters" else "Sounds That Matter",
                        modifier = Modifier.clickable {
                            store.saveSettings(settings.copy(saltyTitle = !settings.saltyTitle))
                        },
                    )
                },
                actions = {
                    Switch(
                        checked = settings.enabled,
                        onCheckedChange = { store.saveSettings(settings.copy(enabled = it)) },
                        modifier = Modifier.padding(end = 12.dp),
                    )
                },
            )
        },
        floatingActionButton = {
            if (tab == 0) {
                FloatingActionButton(onClick = { editing = Person(id = "", name = "") }) {
                    Icon(Icons.Default.Add, contentDescription = "Add person")
                }
            }
        },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            if (!listenerOn) {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                ) {
                    Column(Modifier.padding(16.dp)) {
                        Text("STM can't see notifications yet", fontWeight = FontWeight.Bold)
                        Text("Turn on notification access for STM so it can tell who is texting or calling.")
                        Spacer(Modifier.height(8.dp))
                        Button(onClick = {
                            ctx.startActivity(Intent(SystemSettings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                        }) { Text("Open notification access") }
                    }
                }
            }
            if (listenerOn && !phoneStateOn) {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                ) {
                    Column(Modifier.padding(16.dp)) {
                        Text("Let STM see when the phone is ringing", fontWeight = FontWeight.Bold)
                        Text("Needed so STM's ring lasts as long as the call does. STM never makes or answers calls.")
                        Spacer(Modifier.height(8.dp))
                        Button(onClick = { askPhoneState.launch(android.Manifest.permission.READ_PHONE_STATE) }) {
                            Text("Allow")
                        }
                    }
                }
            }
            if (nags.isNotEmpty()) {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                ) {
                    Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "Reminding you about a missed call from " + nags.values.distinct().joinToString(", "),
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = { Nagger.clear(ctx) }) { Text("Stop") }
                    }
                }
            }
            TabRow(selectedTabIndex = tab) {
                listOf("People", "Activity", "Settings").forEachIndexed { i, label ->
                    Tab(selected = tab == i, onClick = { tab = i }, text = { Text(label) })
                }
            }
            when (tab) {
                0 -> PeopleTab(people, onEdit = { editing = it }, onChange = store::savePeople)
                1 -> ActivityTab(
                    log = log,
                    people = people,
                    onAdd = { name -> if (people.isEmpty()) editing = Person(id = "", name = name) else linking = name },
                    onClear = store::clearLog,
                )
                else -> SettingsTab(settings, store::saveSettings)
            }
        }
    }

    linking?.let { name ->
        AlertDialog(
            onDismissRequest = { linking = null },
            title = { Text("Who is $name?") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(
                        "Apps often show the same person under different names. Pick who this is.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    TextButton(onClick = { linking = null; editing = Person(id = "", name = name) }) {
                        Text("A new person")
                    }
                    people.forEach { p ->
                        TextButton(onClick = {
                            store.savePeople(people.map { if (it.id == p.id) it.copy(aliases = it.aliases + name) else it })
                            linking = null
                        }) { Text("Same person as ${p.name}") }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { linking = null }) { Text("Cancel") } },
        )
    }

    editing?.let { p ->
        PersonDialog(
            initial = p,
            defaults = settings,
            onDismiss = { editing = null },
            onSave = { saved ->
                val list = if (saved.id.isEmpty()) {
                    people + saved.copy(id = UUID.randomUUID().toString())
                } else {
                    people.map { if (it.id == saved.id) saved else it }
                }
                store.savePeople(list)
                editing = null
            },
        )
    }
}

// ---- People ----

@Composable
private fun PeopleTab(people: List<Person>, onEdit: (Person) -> Unit, onChange: (List<Person>) -> Unit) {
    if (people.isEmpty()) {
        EmptyHint("No one here yet. Tap + to add the people whose texts and calls should always be heard.")
        return
    }
    LazyColumn(Modifier.fillMaxSize()) {
        items(people, key = { it.id }) { p ->
            Column(Modifier.fillMaxWidth().clickable { onEdit(p) }.padding(start = 16.dp, end = 4.dp, top = 10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(p.name, style = MaterialTheme.typography.titleMedium)
                        if (p.hasCustomTone) {
                            Text(
                                "Own tone",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        if (p.aliases.isNotEmpty()) {
                            Text(
                                "Also: " + p.aliases.joinToString(", "),
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    IconButton(onClick = { onChange(people.filterNot { it.id == p.id }) }) {
                        Icon(Icons.Default.Delete, contentDescription = "Remove ${p.name}")
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = p.texts,
                        onClick = { onChange(people.map { if (it.id == p.id) it.copy(texts = !p.texts) else it }) },
                        label = { Text("Texts") },
                    )
                    FilterChip(
                        selected = p.calls,
                        onClick = { onChange(people.map { if (it.id == p.id) it.copy(calls = !p.calls) else it }) },
                        label = { Text("Calls") },
                    )
                }
                Spacer(Modifier.height(6.dp))
                HorizontalDivider()
            }
        }
        item { Spacer(Modifier.height(88.dp)) }
    }
}

@Composable
private fun PersonDialog(initial: Person, defaults: Settings, onDismiss: () -> Unit, onSave: (Person) -> Unit) {
    val ctx = LocalContext.current
    var name by remember { mutableStateOf(initial.name) }
    var aliases by remember { mutableStateOf(initial.aliases.joinToString(", ")) }
    var texts by remember { mutableStateOf(initial.texts) }
    var calls by remember { mutableStateOf(initial.calls) }
    var textSound by remember { mutableStateOf(initial.textSoundUri) }
    var ringSound by remember { mutableStateOf(initial.ringSoundUri) }
    var missedSound by remember { mutableStateOf(initial.missedSoundUri) }
    val handler = remember { Handler(Looper.getMainLooper()) }

    val pickText = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == Activity.RESULT_OK) textSound = pickedUri(r.data)?.toString()
    }
    val pickRing = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == Activity.RESULT_OK) ringSound = pickedUri(r.data)?.toString()
    }
    val pickMissed = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == Activity.RESULT_OK) missedSound = pickedUri(r.data)?.toString()
    }

    val pickContact = rememberLauncherForActivityResult(ActivityResultContracts.PickContact()) { uri ->
        if (uri != null) contactName(ctx, uri)?.let { name = it }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial.id.isEmpty()) "Add person" else "Edit person") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = name, onValueChange = { name = it }, singleLine = true,
                    label = { Text("Name, as it appears in notifications") },
                )
                OutlinedButton(onClick = { runCatching { pickContact.launch(null) } }) {
                    Text("Pick from contacts")
                }
                OutlinedTextField(
                    value = aliases, onValueChange = { aliases = it },
                    label = { Text("Other names (commas or one per line)") },
                    supportingText = { Text("Use this if Signal or Messenger shows a different name.") },
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = texts, onClick = { texts = !texts }, label = { Text("Texts") })
                    FilterChip(selected = calls, onClick = { calls = !calls }, label = { Text("Calls") })
                }
                HorizontalDivider()
                Text("Their tones", style = MaterialTheme.typography.titleSmall)
                PersonToneRow(
                    label = "Text",
                    name = soundName(ctx, textSound, "Default"),
                    custom = textSound != null,
                    onTest = { Sounder.playText(ctx, textSound ?: defaults.textSoundUri) },
                    onChange = { pickText.launch(ringtonePicker(RingtoneManager.TYPE_NOTIFICATION, textSound)) },
                    onReset = { textSound = null },
                )
                PersonToneRow(
                    label = "Call ring",
                    name = soundName(ctx, ringSound, "Default"),
                    custom = ringSound != null,
                    onTest = {
                        Sounder.startRing(ctx, ringSound ?: defaults.ringSoundUri, maxMillis = 4_000)
                        handler.postDelayed({ Sounder.stopRing() }, 4_000)
                    },
                    onChange = { pickRing.launch(ringtonePicker(RingtoneManager.TYPE_RINGTONE, ringSound)) },
                    onReset = { ringSound = null },
                )
                PersonToneRow(
                    label = "Missed-call reminder",
                    name = soundName(ctx, missedSound, "Default"),
                    custom = missedSound != null,
                    onTest = { Sounder.playText(ctx, missedSound ?: defaults.missedSoundUri) },
                    onChange = { pickMissed.launch(ringtonePicker(RingtoneManager.TYPE_NOTIFICATION, missedSound)) },
                    onReset = { missedSound = null },
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank(),
                onClick = {
                    onSave(
                        initial.copy(
                            name = name.trim(),
                            aliases = Rules.splitAliases(aliases),
                            texts = texts, calls = calls,
                            textSoundUri = textSound, ringSoundUri = ringSound, missedSoundUri = missedSound,
                        )
                    )
                },
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun PersonToneRow(
    label: String, name: String, custom: Boolean,
    onTest: () -> Unit, onChange: () -> Unit, onReset: () -> Unit,
) {
    Column {
        Text("$label: $name", style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Row {
            TextButton(onClick = onTest) { Text("Test") }
            TextButton(onClick = onChange) { Text("Change") }
            if (custom) TextButton(onClick = onReset) { Text("Use default") }
        }
    }
}

private fun contactName(ctx: Context, uri: Uri): String? = runCatching {
    ctx.contentResolver.query(uri, arrayOf(ContactsContract.Contacts.DISPLAY_NAME), null, null, null)
        ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
}.getOrNull()

// ---- Activity ----

@Composable
private fun ActivityTab(log: List<LogEntry>, people: List<Person>, onAdd: (String) -> Unit, onClear: () -> Unit) {
    val ctx = LocalContext.current
    if (log.isEmpty()) {
        EmptyHint("Nothing yet. Texts and calls from Signal, Messages and Messenger will show here with what STM did about each one.")
        return
    }
    LazyColumn(Modifier.fillMaxSize()) {
        item {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onClear) { Text("Clear") }
            }
        }
        items(log.asReversed()) { e ->
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        e.sender, style = MaterialTheme.typography.titleSmall,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                    )
                    Text(
                        KnownApps.label(e.pkg) + " · " + DateUtils.formatDateTime(ctx, e.time, DateUtils.FORMAT_SHOW_TIME),
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
                Text(e.text, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        e.verdict,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (e.sounded) FontWeight.Bold else FontWeight.Normal,
                        color = if (e.sounded) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    if (!Rules.isKnown(people, e.sender)) {
                        TextButton(onClick = { onAdd(e.sender) }) { Text("Add to list") }
                    }
                }
            }
            HorizontalDivider()
        }
    }
}

// ---- Settings ----

@Composable
private fun SettingsTab(settings: Settings, save: (Settings) -> Unit) {
    val ctx = LocalContext.current
    var phrases by remember { mutableStateOf(settings.ignorePhrases.joinToString("\n")) }
    val handler = remember { Handler(Looper.getMainLooper()) }

    val pickTextSound = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == Activity.RESULT_OK) save(settings.copy(textSoundUri = pickedUri(r.data)?.toString()))
    }
    val pickMissedSound = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == Activity.RESULT_OK) save(settings.copy(missedSoundUri = pickedUri(r.data)?.toString()))
    }
    val pickRingSound = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == Activity.RESULT_OK) save(settings.copy(ringSoundUri = pickedUri(r.data)?.toString()))
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SectionTitle("Bursts of texts")
        Text(
            "When someone sends several texts in a row, play their tone at most once in this many seconds.",
            style = MaterialTheme.typography.bodySmall,
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(0 to "Off", 5 to "5 s", 10 to "10 s", 30 to "30 s", 60 to "1 min").forEach { (sec, label) ->
                FilterChip(
                    selected = settings.textGapSeconds == sec,
                    onClick = { save(settings.copy(textGapSeconds = sec)) },
                    label = { Text(label) },
                )
            }
        }

        HorizontalDivider()
        SectionTitle("Do Not Disturb")
        SwitchRow(
            title = "Stay quiet during Do Not Disturb",
            subtitle = "No texts, rings or reminder beeps while Do Not Disturb or another silencing mode (Bedtime, Driving) is on. A missed-call reminder starts once it ends.",
            checked = settings.quietInDnd,
            onChange = { save(settings.copy(quietInDnd = it)) },
        )

        HorizontalDivider()
        SectionTitle("Volume")
        SwitchRow(
            title = "Use STM's own volume",
            subtitle = "Every STM sound plays at this level, whatever the phone's volumes are set to. Off: it follows the alarm volume.",
            checked = settings.ownVolume,
            onChange = { save(settings.copy(ownVolume = it)) },
        )
        if (settings.ownVolume) {
            var level by remember(settings.volumePercent) { mutableFloatStateOf(settings.volumePercent.toFloat()) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Slider(
                    value = level,
                    onValueChange = { level = it },
                    onValueChangeFinished = {
                        save(settings.copy(volumePercent = level.toInt()))
                        Sounder.playText(ctx, settings.textSoundUri)
                    },
                    valueRange = 10f..100f,
                    modifier = Modifier.weight(1f),
                )
                Text("${level.toInt()}%", modifier = Modifier.width(52.dp).padding(start = 8.dp))
            }
        }

        HorizontalDivider()
        SectionTitle("Default sounds")
        Text(
            "Used for anyone without their own tone. Give a person their own tones by tapping them in People.",
            style = MaterialTheme.typography.bodySmall,
        )
        SoundRow(
            label = "Text sound",
            name = soundName(ctx, settings.textSoundUri, "Default notification sound"),
            onChange = {
                pickTextSound.launch(ringtonePicker(RingtoneManager.TYPE_NOTIFICATION, settings.textSoundUri))
            },
            onTest = { Sounder.playText(ctx, settings.textSoundUri) },
        )
        SoundRow(
            label = "Call ring",
            name = soundName(ctx, settings.ringSoundUri, "Default ringtone"),
            onChange = {
                pickRingSound.launch(ringtonePicker(RingtoneManager.TYPE_RINGTONE, settings.ringSoundUri))
            },
            onTest = {
                Sounder.startRing(ctx, settings.ringSoundUri, maxMillis = 4_000)
                handler.postDelayed({ Sounder.stopRing() }, 4_000)
            },
        )
        SwitchRow(
            title = "Also sound when the ringer is on",
            subtitle = "Off: STM stays quiet when the phone would make its own sound anyway.",
            checked = settings.alsoWhenRingerOn,
            onChange = { save(settings.copy(alsoWhenRingerOn = it)) },
        )

        HorizontalDivider()
        SectionTitle("Missed calls")
        SwitchRow(
            title = "Keep reminding me",
            subtitle = "After a missed call from someone with Calls on, beep again until the missed call is checked or dismissed.",
            checked = settings.missedNag,
            onChange = { save(settings.copy(missedNag = it)) },
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Every")
            listOf(2, 5, 10, 15).forEach { m ->
                FilterChip(
                    selected = settings.missedEveryMinutes == m,
                    onClick = { save(settings.copy(missedEveryMinutes = m)) },
                    label = { Text("$m min") },
                )
            }
        }
        SoundRow(
            label = "Reminder tone",
            name = soundName(ctx, settings.missedSoundUri, "Default notification sound"),
            onChange = {
                pickMissedSound.launch(ringtonePicker(RingtoneManager.TYPE_NOTIFICATION, settings.missedSoundUri))
            },
            onTest = { Sounder.playText(ctx, settings.missedSoundUri) },
        )

        HorizontalDivider()
        SectionTitle("Watch texts from")
        KnownApps.all.forEach { (pkg, label) ->
            SwitchRow(
                title = label, subtitle = null,
                checked = pkg in settings.apps,
                onChange = { on -> save(settings.copy(apps = if (on) settings.apps + pkg else settings.apps - pkg)) },
            )
        }

        HorizontalDivider()
        SectionTitle("Not real text")
        Text(
            "Links are always ignored. A message that is only one of these, or ends with one (\"Alex sent a reel\"), is ignored too. One per line.",
            style = MaterialTheme.typography.bodySmall,
        )
        OutlinedTextField(
            value = phrases, onValueChange = { phrases = it },
            modifier = Modifier.fillMaxWidth().height(220.dp),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                save(settings.copy(ignorePhrases = phrases.lines().map { it.trim() }.filter { it.isNotEmpty() }))
            }) { Text("Save list") }
            OutlinedButton(onClick = {
                phrases = Rules.DEFAULT_IGNORE_PHRASES.joinToString("\n")
                save(settings.copy(ignorePhrases = Rules.DEFAULT_IGNORE_PHRASES))
            }) { Text("Reset") }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
}

@Composable
private fun SoundRow(label: String, name: String, onChange: () -> Unit, onTest: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label)
            Text(name, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        TextButton(onClick = onTest) { Text("Test") }
        Spacer(Modifier.width(4.dp))
        OutlinedButton(onClick = onChange) { Text("Change") }
    }
}

@Composable
private fun SwitchRow(title: String, subtitle: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun EmptyHint(text: String) {
    Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
        Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private fun ringtonePicker(type: Int, current: String?): Intent =
    Intent(RingtoneManager.ACTION_RINGTONE_PICKER)
        .putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, type)
        .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false)
        .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
        .putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, current?.let(Uri::parse))

@Suppress("DEPRECATION")
private fun pickedUri(data: Intent?): Uri? =
    data?.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI)

private fun soundName(ctx: Context, uri: String?, fallback: String): String {
    if (uri == null) return fallback
    return runCatching { RingtoneManager.getRingtone(ctx, Uri.parse(uri))?.getTitle(ctx) }.getOrNull() ?: fallback
}
