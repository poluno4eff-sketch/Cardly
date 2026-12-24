package ru.cardly.mobile.settings

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Brightness6
import androidx.compose.material.icons.filled.Contrast
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Nfc
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.CreditCard
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.launch
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.ScreenLockPortrait
import androidx.compose.material.icons.filled.SettingsBrightness
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Watch
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.res.stringResource
import ru.cardly.mobile.R
import ru.cardly.mobile.data.EmbeddedWatchApk
import ru.cardly.mobile.ui.safeTopPadding
import ru.cardly.mobile.ui.AppSettings
import ru.cardly.mobile.ui.Brand
import ru.cardly.mobile.ui.Panel
import ru.cardly.mobile.ui.PanelDivider
import ru.cardly.mobile.ui.PanelRow
import ru.cardly.mobile.ui.PanelSwitch
import ru.cardly.mobile.ui.SectionTitle
import ru.cardly.mobile.ui.ThemeMode

@Composable
fun SettingsScreen(
    settings: AppSettings,
    version: String,
    onChange: (AppSettings) -> Unit,
    onBack: () -> Unit,
    onSync: () -> Unit,
    onExport: () -> Unit,
    onImport: () -> Unit,
    backupFolder: String,
    backupStatus: String?,
    onPickBackupFolder: () -> Unit,
    payCardPath: String?,
    watchStatus: String? = null,
    onPayCardCamera: () -> Unit,
    onPayCardGallery: () -> Unit,
    onPayCardRemove: () -> Unit,
) {
    var payMenu by remember { mutableStateOf(false) }
    var licensesOpen by remember { mutableStateOf(false) }
    var savingWatchApk by remember { mutableStateOf(false) }
    var savedWatchStatus by remember { mutableStateOf<String?>(null) }
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    val watchApkSaveLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(EmbeddedWatchApk.APK_MIME),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        savingWatchApk = true
        scope.launch {
            val ok = EmbeddedWatchApk.saveToUri(context, uri)
            savingWatchApk = false
            if (ok) {
                val fileName = EmbeddedWatchApk.fileName(version)
                savedWatchStatus = context.getString(R.string.settings_save_watch_apk_saved, fileName)
                Toast.makeText(context, context.getString(R.string.settings_save_watch_apk_toast_saved_short), Toast.LENGTH_LONG).show()
            } else {
                Toast.makeText(context, context.getString(R.string.settings_save_watch_apk_toast_failed), Toast.LENGTH_LONG).show()
            }
        }
    }
    val isDarkEffective = when (settings.themeMode) {
        ThemeMode.SYSTEM -> androidx.compose.foundation.isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    if (licensesOpen) androidx.compose.material3.AlertDialog(
        onDismissRequest = { licensesOpen = false },
        title = { Text(stringResource(R.string.settings_licenses_title)) },
        text = {
            Text(
                stringResource(R.string.settings_licenses_body, version),
                fontSize = 14.sp,
            )
        },
        confirmButton = {
            androidx.compose.material3.TextButton(onClick = {
                licensesOpen = false
                runCatching {
                    context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://github.com/poluno4eff-sketch/Cardly")))
                }
            }) { Text(stringResource(R.string.settings_source_code)) }
        },
        dismissButton = { androidx.compose.material3.TextButton(onClick = { licensesOpen = false }) { Text(stringResource(R.string.common_close)) } },
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    )
    BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).safeTopPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().height(64.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.common_back)) }
            Text(stringResource(R.string.settings_title), style = MaterialTheme.typography.headlineMedium)
        }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            SectionTitle(stringResource(R.string.settings_section_appearance))
            Panel {
                Row(Modifier.fillMaxWidth().padding(10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ThemeChoice(Icons.Filled.SettingsBrightness, stringResource(R.string.settings_theme_system), settings.themeMode == ThemeMode.SYSTEM, Modifier.weight(1f)) {
                        onChange(settings.copy(themeMode = ThemeMode.SYSTEM))
                    }
                    ThemeChoice(Icons.Filled.LightMode, stringResource(R.string.settings_theme_light), settings.themeMode == ThemeMode.LIGHT, Modifier.weight(1f)) {
                        onChange(settings.copy(themeMode = ThemeMode.LIGHT))
                    }
                    ThemeChoice(Icons.Filled.DarkMode, stringResource(R.string.settings_theme_dark), settings.themeMode == ThemeMode.DARK, Modifier.weight(1f)) {
                        onChange(settings.copy(themeMode = ThemeMode.DARK))
                    }
                }
                PanelDivider()
                PanelSwitch(
                    Icons.Filled.Contrast, Color(0xFF9AA4B5),
                    stringResource(R.string.settings_amoled_title),
                    stringResource(if (isDarkEffective) R.string.settings_amoled_sub_dark else R.string.settings_amoled_sub_light),
                    settings.amoled,
                ) {
                    onChange(settings.copy(amoled = it))
                }
                PanelDivider()
                PanelSwitch(Icons.Filled.ScreenLockPortrait, Brand.cyan, stringResource(R.string.settings_lock_portrait), null, settings.lockPortrait) {
                    onChange(settings.copy(lockPortrait = it))
                }
            }

            SectionTitle(stringResource(R.string.settings_section_card_display))
            Panel {
                PanelSwitch(Icons.Filled.Image, Brand.violet, stringResource(R.string.settings_show_card_image), null, settings.showCardImage) {
                    onChange(settings.copy(showCardImage = it))
                }
                PanelDivider()
                PanelSwitch(Icons.Filled.WbSunny, Color(0xFFFFB020), stringResource(R.string.settings_max_brightness), null, settings.maximumBrightness) {
                    onChange(settings.copy(maximumBrightness = it))
                }
                PanelDivider()
                PanelRow(Icons.Filled.Brightness6, Color(0xFF4CC9F0), stringResource(R.string.settings_keep_screen_title), null, trailing = null)
                Row(
                    Modifier.fillMaxWidth().padding(start = 64.dp, end = 14.dp, bottom = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    val offLabel = stringResource(R.string.settings_off)
                    val alwaysLabel = stringResource(R.string.settings_always)
                    listOf(0 to offLabel, 1 to "1", 3 to "3", 5 to "5", -1 to alwaysLabel).forEach { (minutes, title) ->
                        val selected = settings.keepScreenMinutes == minutes
                        Box(
                            Modifier.weight(if (minutes == 0 || minutes == -1) 1.6f else 1f).height(44.dp).clip(RoundedCornerShape(12.dp))
                                .background(if (selected) Brand.gradient else SolidColor(MaterialTheme.colorScheme.surfaceContainerHighest))
                                .clickable { onChange(settings.copy(keepScreenMinutes = minutes)) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(title, color = if (selected) Color.White else MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        }
                    }
                }
                PanelDivider()
                PanelSwitch(Icons.Filled.Nfc, Brand.danger, stringResource(R.string.settings_nfc_protection), null, settings.nfcProtection) {
                    onChange(settings.copy(nfcProtection = it))
                }
                PanelDivider()
                PanelSwitch(Icons.Filled.SwapHoriz, Brand.cyan, stringResource(R.string.settings_card_switcher), null, settings.cardSwitcher) {
                    onChange(settings.copy(cardSwitcher = it))
                }
            }

            SectionTitle(stringResource(R.string.settings_section_wear))
            Panel {
                PanelRow(Icons.Filled.Watch, Brand.blue, stringResource(R.string.settings_sync_watch), watchStatus ?: stringResource(R.string.settings_sync_only_loyalty), onClick = onSync, trailing = {
                    Icon(Icons.Filled.Sync, null, tint = MaterialTheme.colorScheme.primary)
                })
                PanelDivider()
                Box {
                    PanelRow(Icons.Filled.CreditCard, Brand.violet, stringResource(R.string.settings_pay_card_title), stringResource(if (payCardPath == null) R.string.settings_pay_card_default else R.string.settings_pay_card_custom), onClick = { payMenu = true }, trailing = {
                        val preview by ru.cardly.mobile.data.rememberImage(payCardPath, 240)
                        preview?.let {
                            androidx.compose.foundation.Image(
                                it.asImageBitmap(), null,
                                Modifier.width(52.dp).height(33.dp).clip(RoundedCornerShape(6.dp)),
                                contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                            )
                        } ?: Icon(Icons.Filled.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    })
                    ru.cardly.mobile.ui.CardlyMenu(payMenu, { payMenu = false }) {
                        ru.cardly.mobile.ui.MenuRow(stringResource(R.string.settings_pay_card_take_photo), Icons.Filled.CameraAlt) { payMenu = false; onPayCardCamera() }
                        ru.cardly.mobile.ui.MenuRow(stringResource(R.string.settings_pay_card_gallery), Icons.Filled.Image) { payMenu = false; onPayCardGallery() }
                        if (payCardPath != null) ru.cardly.mobile.ui.MenuRow(stringResource(R.string.settings_pay_card_remove), Icons.Filled.Delete, danger = true) { payMenu = false; onPayCardRemove() }
                    }
                }
                PanelDivider()
                PanelRow(
                    icon = Icons.Filled.Download,
                    tint = Brand.cyan,
                    title = stringResource(R.string.settings_save_watch_apk),
                    subtitle = when {
                        savingWatchApk -> stringResource(R.string.settings_save_watch_apk_saving)
                        savedWatchStatus != null -> savedWatchStatus
                        else -> stringResource(R.string.settings_save_watch_apk_default)
                    },
                    onClick = if (savingWatchApk) null else ({
                        savingWatchApk = true
                        scope.launch {
                            when (val result = EmbeddedWatchApk.saveToDownloads(context, version)) {
                                is EmbeddedWatchApk.SaveResult.Saved -> {
                                    savingWatchApk = false
                                    savedWatchStatus = context.getString(R.string.settings_save_watch_apk_in_downloads, result.fileName)
                                    Toast.makeText(
                                        context,
                                        context.getString(R.string.settings_save_watch_apk_toast_saved, result.fileName),
                                        Toast.LENGTH_LONG,
                                    ).show()
                                }

                                is EmbeddedWatchApk.SaveResult.NeedsDocumentPicker -> {
                                    savingWatchApk = false
                                    watchApkSaveLauncher.launch(result.fileName)
                                }

                                is EmbeddedWatchApk.SaveResult.Error -> {
                                    savingWatchApk = false
                                    Toast.makeText(context, result.message, Toast.LENGTH_LONG).show()
                                }
                            }
                        }
                    }),
                    trailing = {
                        if (savingWatchApk) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        } else {
                            Icon(Icons.Filled.Download, null, tint = MaterialTheme.colorScheme.primary)
                        }
                    },
                )
            }

            SectionTitle(stringResource(R.string.settings_section_backups))
            Panel {
                PanelRow(Icons.Filled.Schedule, Color(0xFF2ECC71), stringResource(R.string.settings_auto_backup), backupStatus, trailing = null)
                Row(
                    Modifier.fillMaxWidth().padding(start = 64.dp, end = 14.dp, bottom = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    listOf(
                        0 to stringResource(R.string.settings_off),
                        1 to stringResource(R.string.settings_auto_daily),
                        7 to stringResource(R.string.settings_auto_weekly),
                    ).forEach { (days, title) ->
                        val selected = settings.autoBackupDays == days
                        Box(
                            Modifier.weight(if (days == 0) 0.8f else 1.3f).height(44.dp).clip(RoundedCornerShape(12.dp))
                                .background(if (selected) Brand.gradient else SolidColor(MaterialTheme.colorScheme.surfaceContainerHighest))
                                .clickable { onChange(settings.copy(autoBackupDays = days)) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(title, color = if (selected) Color.White else MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, maxLines = 1)
                        }
                    }
                }
                PanelDivider()
                PanelRow(Icons.Filled.Folder, Color(0xFFFFB020), stringResource(R.string.settings_backup_folder), backupFolder, onClick = onPickBackupFolder)
                PanelDivider()
                PanelRow(Icons.Filled.Save, Color(0xFF2ECC71), stringResource(R.string.settings_backup_export), null, onClick = onExport)
                PanelDivider()
                PanelRow(Icons.Filled.Restore, Color(0xFFFF8A3D), stringResource(R.string.settings_backup_import), null, onClick = onImport)
            }

            SectionTitle(stringResource(R.string.settings_section_about))
            Panel {
                PanelRow(
                    icon = Icons.Filled.Favorite,
                    tint = Color(0xFFFF6B81),
                    title = stringResource(R.string.settings_support_title),
                    subtitle = stringResource(R.string.settings_support_sub_en),
                    onClick = {
                        runCatching {
                            context.startActivity(
                                android.content.Intent(
                                    android.content.Intent.ACTION_VIEW,
                                    android.net.Uri.parse("https://github.com/poluno4eff-sketch/Cardly#support"),
                                ),
                            )
                        }.onFailure {
                            Toast.makeText(context, context.getString(R.string.settings_browser_failed), Toast.LENGTH_SHORT).show()
                        }
                    },
                )
            }

            Column(
                Modifier.fillMaxWidth().padding(vertical = 20.dp).clip(RoundedCornerShape(16.dp))
                    .clickable { licensesOpen = true }.padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("Cardly $version", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("by Alex", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    "poluno4eff", fontSize = 12.sp, color = MaterialTheme.colorScheme.primary.copy(alpha = 0.85f),
                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable {
                        runCatching {
                            context.startActivity(android.content.Intent(android.content.Intent.ACTION_SENDTO, android.net.Uri.parse("mailto:poluno4eff@gmail.com")))
                        }
                    }.padding(horizontal = 8.dp, vertical = 2.dp),
                )
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun ThemeChoice(icon: ImageVector, title: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier.clip(RoundedCornerShape(16.dp))
            .background(if (selected) Brand.gradient else SolidColor(MaterialTheme.colorScheme.surfaceContainerHighest))
            .clickable(onClick = onClick).padding(vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val color = if (selected) Color.White else MaterialTheme.colorScheme.onSurface
        Icon(icon, null, tint = color)
        Text(title, Modifier.padding(top = 6.dp), color = color, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
    }
}
