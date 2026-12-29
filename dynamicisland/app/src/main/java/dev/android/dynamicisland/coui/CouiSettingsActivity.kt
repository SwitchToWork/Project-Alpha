package dev.android.dynamicisland.coui

import android.content.Intent
import android.content.SharedPreferences
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.itos.coui.layout.Divider
import com.itos.coui.layout.Group
import com.itos.coui.layout.Item
import com.itos.coui.layout.Scaffold
import com.itos.coui.segmentbutton.SegmentedControl
import com.itos.coui.switch.Switch
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text as CouiText
import com.itos.coui.theme.CouiTheme
import com.itos.coui.topappbar.TopAppBar
import dev.android.dynamicisland.settings.ModuleSettings
import dev.android.dynamicisland.settings.SettingsActivity

/**
 * The module's settings in the COUI (ColorOS 17) look.
 *
 * A second, Compose-drawn way into the same preferences the Java settings app writes: every switch
 * here is one of the module's own keys, read and written through [ModuleSettings.openStore], so a
 * change reaches System UI exactly as it does from the One UI screen.
 */
class CouiSettingsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = ModuleSettings.openStore(this)
        setContent {
            CouiTheme(darkTheme = isSystemInDarkTheme()) {
                CouiSettingsScreen(
                    prefs = prefs,
                    onAllSettings = {
                        startActivity(Intent(this, SettingsActivity::class.java))
                        finish()
                    },
                )
            }
        }
    }
}

@Composable
private fun CouiSettingsScreen(
    prefs: SharedPreferences,
    onAllSettings: () -> Unit,
) {
    Scaffold(
        topBar = { TopAppBar(title = { CouiText(text = "Dynamic Island", kind = CouiTextKind.TopBar) }) },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
        ) {
            item {
                Group(title = "Look") {
                    Toggle(prefs, ModuleSettings.KEY_CARD_HEADER, "Card header", "Show the app name above the island", true)
                    Divider()
                    Toggle(prefs, ModuleSettings.KEY_VISUALIZER, "Music visualiser", "Bars that follow the sound", true)
                    Divider()
                    Toggle(prefs, ModuleSettings.KEY_HAPTICS, "Haptics", "Vibrate when the island reacts", true)
                    Divider()
                    Toggle(prefs, ModuleSettings.KEY_LOW_PERFORMANCE, "Low performance mode", "Lighter effects, less battery", false)
                }
            }

            item {
                Group(title = "Events") {
                    Toggle(prefs, ModuleSettings.KEY_EVENT_CHARGING, "Charging", "The island opens when the charger goes in", true)
                    Divider()
                    Toggle(prefs, ModuleSettings.KEY_EVENT_HEADSET, "Headset", "When earphones connect", false)
                    Divider()
                    Toggle(prefs, ModuleSettings.KEY_EVENT_BLUETOOTH, "Bluetooth", "When a Bluetooth device connects", true)
                    Divider()
                    Toggle(prefs, ModuleSettings.KEY_EVENT_RINGER, "Ringer", "When the ringer mode changes", true)
                }
            }

            item {
                Group(title = "Charging") {
                    Toggle(prefs, ModuleSettings.KEY_CHARGING_PERCENT_RING, "Percentage ring", "Show the level as a number while charging", false)
                    Divider()
                    Toggle(prefs, ModuleSettings.KEY_WIDE_CHARGING_POPUP, "Wide charging popup", "The larger charging card", true)
                    Divider()
                    Toggle(prefs, ModuleSettings.KEY_CHARGING_INFO, "Charging details", "Watts, temperature and time left", false)
                }
            }

            item {
                Group(title = "Island") {
                    Toggle(prefs, ModuleSettings.KEY_UNLOCK_NOTICE, "Unlock notice", "A short pill when the phone unlocks", false)
                    Divider()
                    Toggle(prefs, ModuleSettings.KEY_PEEK_PROGRESS, "Peek progress", "A thin progress line on the pill", false)
                }
            }

            item {
                Group(title = "Style") {
                    MaterialStyleRow(prefs)
                }
            }

            item {
                Group(title = "Everything else") {
                    Item(
                        title = { CouiText(text = "Open the full settings", kind = CouiTextKind.ItemTitle) },
                        summary = { CouiText(text = "Every option the module has, in the One UI screen", kind = CouiTextKind.ItemSummary) },
                        onClick = onAllSettings,
                    )
                }
            }
        }
    }
}

/** One module switch: the preference is the state, written the moment the switch moves. */
@Composable
private fun Toggle(
    prefs: SharedPreferences,
    key: String,
    title: String,
    summary: String,
    default: Boolean,
) {
    var checked by remember { mutableStateOf(prefs.getBoolean(key, default)) }
    Item(
        title = { CouiText(text = title, kind = CouiTextKind.ItemTitle) },
        summary = { CouiText(text = summary, kind = CouiTextKind.ItemSummary) },
        trailing = {
            Switch(
                checked = checked,
                onCheckedChange = { value ->
                    checked = value
                    prefs.edit().putBoolean(key, value).apply()
                },
            )
        },
    )
}

/** Frosted or classic material, as one COUI segmented control. */
@Composable
private fun MaterialStyleRow(prefs: SharedPreferences) {
    var selected by remember {
        mutableIntStateOf(prefs.getInt(ModuleSettings.KEY_MATERIAL_STYLE, ModuleSettings.MATERIAL_FROSTED))
    }
    Item(
        title = { CouiText(text = "Material", kind = CouiTextKind.ItemTitle) },
        summary = { CouiText(text = "Frosted blur or the classic panel", kind = CouiTextKind.ItemSummary) },
        trailing = {
            SegmentedControl(
                labels = listOf("Frosted", "Classic"),
                selectedIndex = selected.coerceIn(0, 1),
                onSelected = { index ->
                    selected = index
                    prefs.edit().putInt(ModuleSettings.KEY_MATERIAL_STYLE, index).apply()
                },
            )
        },
    )
}
