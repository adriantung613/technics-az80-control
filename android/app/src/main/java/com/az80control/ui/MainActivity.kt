package com.az80control.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.TextUtils
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.core.graphics.drawable.toBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.az80control.Az80Application
import com.az80control.R
import com.az80control.bluetooth.AudioCodec
import com.az80control.bluetooth.Az80BluetoothController.BatteryInfo
import com.az80control.bluetooth.Az80BluetoothController.ConnectionState
import com.az80control.bluetooth.Az80Protocol.CodecPriority
import com.az80control.bluetooth.Az80Protocol.LatencyMode
import com.az80control.bluetooth.ShizukuCodecController
import com.az80control.data.Az80Settings
import com.az80control.monitor.AppMonitorService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToLong

private object TechnicsColors {
    val Background = Color(0xFF141414)
    val CardSurface = Color(0xFF202020)
    val CardBorder = Color(0xFF353535)
    val Divider = Color(0xFF2C2C2C)
    val TextPrimary = Color(0xFFF2F2F2)
    val TextSecondary = Color(0xFF9E9E9E)
    val TextDisabled = Color(0xFF555555)
    val Gold = Color(0xFFE0C45C)
    val BatteryGreen = Color(0xFF4CD964)
    val BatteryYellow = Color(0xFFF5C518)
    val BatteryRed = Color(0xFFFF453A)
    val NavBar = Color(0xFF1A1A1A)
}

private val TechnicsDarkScheme = darkColorScheme(
    primary = TechnicsColors.Gold,
    onPrimary = Color.Black,
    background = TechnicsColors.Background,
    surface = TechnicsColors.CardSurface,
    onBackground = TechnicsColors.TextPrimary,
    onSurface = TechnicsColors.TextPrimary
)

data class InstalledApp(
    val label: String,
    val packageName: String,
    val icon: ImageBitmap?
)

private enum class ConnectionInfoTopic(val title: String, val body: String) {
    DELAY_MODE(
        title = "Delay Mode",
        body = "• Automatic: Balanced connection for everyday listening and calls.\n" +
            "• Stable Audio: Increases buffering to prevent dropouts in crowded wireless areas.\n" +
            "• Low Latency: Minimizes audio-to-screen delay for gaming and video.\n" +
            "Your selection here is saved as the base default when no custom app is active."
    ),
    CONNECTION_PRIORITY(
        title = "Connection Priority",
        body = "• Prioritize Connectivity: Focuses on stability using AAC/SBC and disables LDAC on the earbuds.\n" +
            "• Prioritize Sound Quality: Enables high-bitrate LDAC alongside AAC/SBC.\n" +
            "Manual control only—automatically syncs with your earbuds' current setting."
    ),
    BLUETOOTH_CODEC(
        title = "Bluetooth Codec (Android)",
        body = "Selects the active Android A2DP codec (SBC, AAC, or LDAC) after linking EAH-AZ80 via Android Companion Device (no root/Shizuku needed).\n" +
            "Unavailable codecs—such as LDAC while Prioritize Connectivity is active—are greyed out."
    ),
    TRUE_GAME_MODE(
        title = "True Game Mode (Experimental)",
        body = "Sends Airoha's native Game Mode command (0x1101) directly to the earbuds' DSP.\n" +
            "Unlike Delay Mode (0x003B), this attempts to lower latency without rebooting Bluetooth."
    )
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as Az80Application
        setContent {
            MaterialTheme(colorScheme = TechnicsDarkScheme) {
                AudioControlRoot(app)
            }
        }
    }
}

@Composable
fun AudioControlRoot(app: Az80Application) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by app.preferences.settings.collectAsState(initial = null)
    val connectionState by app.bluetoothController.connectionState.collectAsState()
    val currentMode by app.bluetoothController.currentMode.collectAsState()
    val currentCodecPriority by app.bluetoothController.currentCodecPriority.collectAsState()
    val batteryInfo by app.bluetoothController.batteryInfo.collectAsState()
    val agentIsRight by app.bluetoothController.agentIsRight.collectAsState()
    val fallbackCodec by app.bluetoothController.activeCodec.collectAsState()

    val directAccessBlocked by app.shizukuCodecController.directAccessBlocked.collectAsState()
    val companionAssociated by app.shizukuCodecController.companionAssociated.collectAsState()
    val shizukuAvailable by app.shizukuCodecController.shizukuAvailable.collectAsState()
    val shizukuGranted by app.shizukuCodecController.shizukuGranted.collectAsState()
    val shizukuActiveCodec by app.shizukuCodecController.activeCodec.collectAsState()
    val selectableCodecs by app.shizukuCodecController.selectableCodecs.collectAsState()

    var selectedTab by remember { mutableIntStateOf(0) }
    var showConnectionModePage by remember { mutableStateOf(false) }
    var showAutoModePage by remember { mutableStateOf(false) }
    var showAppRules by remember { mutableStateOf(false) }
    var hasBtPermission by remember { mutableStateOf(app.bluetoothController.hasConnectPermission()) }
    var isAccessibilityEnabled by remember { mutableStateOf(isAccessibilityServiceEnabled(context)) }
    var searchQuery by remember { mutableStateOf("") }
    var installedApps by remember { mutableStateOf<List<InstalledApp>>(emptyList()) }

    val btPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasBtPermission = granted
        if (granted) {
            app.bluetoothController.connectAsync()
        }
    }

    val notifPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        scope.launch { app.preferences.setShowNotification(granted) }
    }

    val cdmLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) {
        val dev = app.bluetoothController.resolveTargetDevice(settings?.deviceAddress)
        app.shizukuCodecController.refreshCodecStatus(dev)
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasBtPermission = app.bluetoothController.hasConnectPermission()
                isAccessibilityEnabled = isAccessibilityServiceEnabled(context)
                app.bluetoothController.refreshTelemetryAsync()
                val dev = app.bluetoothController.resolveTargetDevice(settings?.deviceAddress)
                app.shizukuCodecController.refreshCodecStatus(dev)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(Unit) {
        installedApps = withContext(Dispatchers.IO) { loadLaunchableApps(context) }
        if (hasBtPermission) {
            app.bluetoothController.connectAsync()
        }
    }

    LaunchedEffect(connectionState) {
        if (connectionState is ConnectionState.Connected) {
            while (true) {
                kotlinx.coroutines.delay(4000L)
                app.bluetoothController.refreshBatteryAndChannelAsync()
            }
        }
    }

    val currentSettings = settings ?: return
    val effectiveCodecs = remember(selectableCodecs, currentCodecPriority) {
        ShizukuCodecController.effectiveAvailableCodecs(selectableCodecs, currentCodecPriority)
    }
    val displayCodecLabel = shizukuActiveCodec?.label ?: fallbackCodec

    if (showAppRules) {
        BackHandler { showAppRules = false }
        Scaffold(containerColor = TechnicsColors.Background) { padding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(TechnicsColors.Background)
                    .padding(padding)
            ) {
                AppRulesScreen(
                    installedApps = installedApps,
                    automaticPackages = currentSettings.automaticPackages,
                    lowLatencyPackages = currentSettings.lowLatencyPackages,
                    stableAudioPackages = currentSettings.stableAudioPackages,
                    sbcPackages = currentSettings.sbcPackages,
                    aacPackages = currentSettings.aacPackages,
                    ldacPackages = currentSettings.ldacPackages,
                    forceReapplyPackages = currentSettings.forceReapplyPackages,
                    autoCodecEnabled = currentSettings.autoCodecEnabled,
                    availableCodecs = effectiveCodecs,
                    searchQuery = searchQuery,
                    onSearchChange = { searchQuery = it },
                    onModeSelected = { pkg, mode ->
                        scope.launch { app.preferences.setAppMode(pkg, mode) }
                    },
                    onCodecSelected = { pkg, codec ->
                        scope.launch { app.preferences.setAppCodec(pkg, codec) }
                    },
                    onForceReapplyChanged = { pkg, enabled ->
                        scope.launch { app.preferences.setAppForceReapply(pkg, enabled) }
                    },
                    onBack = { showAppRules = false }
                )
            }
        }
        return
    }

    if (showConnectionModePage) {
        BackHandler { showConnectionModePage = false }
        Scaffold(containerColor = TechnicsColors.Background) { padding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(TechnicsColors.Background)
                    .padding(padding)
            ) {
                ConnectionModeScreen(
                    connectionState = connectionState,
                    currentMode = currentMode ?: currentSettings.preferredDelayMode,
                    currentCodecPriority = currentCodecPriority,
                    activeCodec = shizukuActiveCodec ?: currentSettings.preferredCodec,
                    availableCodecs = effectiveCodecs,
                    directAccessBlocked = directAccessBlocked,
                    companionAssociated = companionAssociated,
                    shizukuAvailable = shizukuAvailable,
                    shizukuGranted = shizukuGranted,
                    hasBtPermission = hasBtPermission,
                    onRequestBtPermission = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            btPermLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
                        }
                    },
                    onConnect = { app.bluetoothController.connectAsync() },
                    onSetMode = { mode ->
                        scope.launch { app.preferences.setPreferredDelayMode(mode) }
                        app.bluetoothController.setModeAsync(mode, force = true)
                    },
                    onSetCodecPriority = { priority ->
                        app.bluetoothController.setCodecPriorityAsync(priority)
                    },
                    onSetCodec = { codec ->
                        scope.launch { app.preferences.setPreferredCodec(codec) }
                        val dev = app.bluetoothController.resolveTargetDevice(currentSettings.deviceAddress)
                        app.shizukuCodecController.setCodec(dev, codec)
                    },
                    onLinkCompanion = {
                        val dev = app.bluetoothController.resolveTargetDevice(currentSettings.deviceAddress)
                        if (dev != null) {
                            app.shizukuCodecController.requestCompanionAssociation(
                                device = dev,
                                onIntentSender = { sender ->
                                    cdmLauncher.launch(IntentSenderRequest.Builder(sender).build())
                                }
                            )
                        }
                    },
                    onRequestShizuku = { app.shizukuCodecController.requestPermission() },
                    onBack = { showConnectionModePage = false }
                )
            }
        }
        return
    }

    if (showAutoModePage) {
        BackHandler { showAutoModePage = false }
        Scaffold(containerColor = TechnicsColors.Background) { padding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(TechnicsColors.Background)
                    .padding(padding)
            ) {
                AutomaticModeChangeScreen(
                    settings = currentSettings,
                    onAutoSwitchChange = { scope.launch { app.preferences.setAutoSwitchEnabled(it) } },
                    onAutoCodecChange = { scope.launch { app.preferences.setAutoCodecEnabled(it) } },
                    onEnterDelayChange = { scope.launch { app.preferences.setDebounceMs(it) } },
                    onExitDelayChange = { scope.launch { app.preferences.setExitBufferMs(it) } },
                    onWindowChange = { scope.launch { app.preferences.setRateLimitWindowMs(it) } },
                    onOpenAppRules = { showAppRules = true },
                    onBack = { showAutoModePage = false }
                )
            }
        }
        return
    }

    Scaffold(
        containerColor = TechnicsColors.Background,
        bottomBar = {
            NavigationBar(
                containerColor = TechnicsColors.NavBar,
                tonalElevation = 0.dp
            ) {
                val navColors = NavigationBarItemDefaults.colors(
                    selectedIconColor = TechnicsColors.TextPrimary,
                    selectedTextColor = TechnicsColors.TextPrimary,
                    unselectedIconColor = TechnicsColors.TextSecondary,
                    unselectedTextColor = TechnicsColors.TextSecondary,
                    indicatorColor = Color.Transparent
                )
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    icon = { Icon(Icons.Default.Home, contentDescription = "Home") },
                    label = { Text("Home", fontSize = 11.sp) },
                    colors = navColors
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    icon = { Icon(Icons.Default.Settings, contentDescription = "Settings") },
                    label = { Text("Settings", fontSize = 11.sp) },
                    colors = navColors
                )
            }
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(TechnicsColors.Background)
                .padding(padding)
        ) {
            when (selectedTab) {
                0 -> HomeTab(
                    connectionState = connectionState,
                    currentMode = currentMode ?: currentSettings.preferredDelayMode,
                    currentCodecPriority = currentCodecPriority,
                    batteryInfo = batteryInfo,
                    agentIsRight = agentIsRight,
                    activeCodec = displayCodecLabel ?: currentSettings.preferredCodec?.label,
                    settings = currentSettings,
                    hasBtPermission = hasBtPermission,
                    isAccessibilityEnabled = isAccessibilityEnabled,
                    onRequestBtPermission = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            btPermLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
                        }
                    },
                    onOpenAccessibility = {
                        context.startActivity(
                            Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    },
                    onOpenConnectionMode = { showConnectionModePage = true },
                    onOpenAutomaticModeChange = { showAutoModePage = true }
                )

                1 -> SettingsTab(
                    settings = currentSettings,
                    onShowNotificationChange = { enabled ->
                        if (enabled &&
                            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                            !app.notificationManager.hasNotificationPermission()
                        ) {
                            notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } else {
                            scope.launch { app.preferences.setShowNotification(enabled) }
                        }
                    },
                    onAutoRoleSwitchChange = { enabled ->
                        scope.launch {
                            app.preferences.setAutoRoleSwitch(enabled)
                            if (enabled) {
                                app.bluetoothController.refreshBatteryAndChannelAsync()
                            }
                        }
                    }
                )
            }
        }
    }
}

@Composable
private fun HomeTab(
    connectionState: ConnectionState,
    currentMode: LatencyMode?,
    currentCodecPriority: CodecPriority?,
    batteryInfo: BatteryInfo,
    agentIsRight: Boolean?,
    activeCodec: String?,
    settings: Az80Settings,
    hasBtPermission: Boolean,
    isAccessibilityEnabled: Boolean,
    onRequestBtPermission: () -> Unit,
    onOpenAccessibility: () -> Unit,
    onOpenConnectionMode: () -> Unit,
    onOpenAutomaticModeChange: () -> Unit
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Spacer(Modifier.height(10.dp))
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "Technics",
                    color = TechnicsColors.TextPrimary,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Serif,
                    letterSpacing = 0.5.sp
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    text = "EAH-AZ80",
                    color = TechnicsColors.TextPrimary,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Normal,
                    letterSpacing = 1.sp
                )
                Spacer(Modifier.height(8.dp))
                HorizontalDivider(
                    modifier = Modifier.fillMaxWidth(0.75f),
                    color = TechnicsColors.Divider
                )
                Spacer(Modifier.height(14.dp))

                val isConnected = connectionState is ConnectionState.Connected
                val statusBadgeText = when (connectionState) {
                    is ConnectionState.Connected -> activeCodec ?: "--"
                    is ConnectionState.Connecting -> "Connecting..."
                    is ConnectionState.Disconnected, is ConnectionState.Error -> "Disconnected"
                }
                val statusBadgeColor = when (connectionState) {
                    is ConnectionState.Connected -> TechnicsColors.TextPrimary
                    is ConnectionState.Connecting -> TechnicsColors.Gold
                    is ConnectionState.Disconnected, is ConnectionState.Error -> TechnicsColors.TextSecondary
                }
                Box(
                    modifier = Modifier
                        .border(
                            1.dp,
                            if (isConnected) TechnicsColors.TextSecondary else TechnicsColors.CardBorder,
                            RoundedCornerShape(2.dp)
                        )
                        .padding(horizontal = 12.dp, vertical = 3.dp)
                ) {
                    Text(
                        text = statusBadgeText,
                        color = statusBadgeColor,
                        fontSize = 12.sp,
                        letterSpacing = 1.sp
                    )
                }

                Spacer(Modifier.height(14.dp))
                Az80HeroIllustration(modifier = Modifier.fillMaxWidth().height(115.dp))
                Spacer(Modifier.height(12.dp))
                BatteryReadoutRow(batteryInfo = batteryInfo, agentIsRight = agentIsRight)
                Spacer(Modifier.height(8.dp))
            }
        }

        if (!hasBtPermission) {
            item {
                TechnicsMenuCard(
                    title = "Bluetooth Permission Required",
                    subtitle = "Grant Nearby Devices access to connect to your EAH-AZ80",
                    onClick = onRequestBtPermission
                )
            }
        } else if (!isAccessibilityEnabled) {
            item {
                TechnicsMenuCard(
                    title = "Enable App Monitor",
                    subtitle = "Tap to enable Audio Control App Monitor in Accessibility Settings",
                    onClick = onOpenAccessibility
                )
            }
        }

        // Section 1: Connection Mode (navigates to dedicated ConnectionModeScreen)
        item {
            val modeText = currentMode?.label ?: "Not Synced"
            val priorityText = currentCodecPriority?.label
            val subtitle = if (priorityText != null) "$modeText  •  $priorityText" else modeText
            TechnicsMenuCard(
                title = "Connection Mode",
                subtitle = subtitle,
                onClick = onOpenConnectionMode
            )
        }

        // Section 2: Automatic Mode Change (navigates to dedicated AutomaticModeChangeScreen)
        item {
            val configuredCount = (settings.automaticPackages +
                settings.lowLatencyPackages +
                settings.stableAudioPackages +
                settings.sbcPackages +
                settings.aacPackages +
                settings.ldacPackages +
                settings.forceReapplyPackages).size
            TechnicsMenuCard(
                title = "Automatic Mode Change",
                subtitle = if (settings.autoSwitchEnabled || settings.autoCodecEnabled) {
                    "ON  •  $configuredCount custom apps"
                } else {
                    "OFF"
                },
                onClick = onOpenAutomaticModeChange
            )
        }

        item { Spacer(Modifier.height(12.dp)) }
    }
}

@Composable
private fun ConnectionModeScreen(
    connectionState: ConnectionState,
    currentMode: LatencyMode?,
    currentCodecPriority: CodecPriority?,
    activeCodec: AudioCodec?,
    availableCodecs: Set<AudioCodec>,
    directAccessBlocked: Boolean,
    companionAssociated: Boolean,
    shizukuAvailable: Boolean,
    shizukuGranted: Boolean,
    hasBtPermission: Boolean,
    onRequestBtPermission: () -> Unit,
    onConnect: () -> Unit,
    onSetMode: (LatencyMode) -> Unit,
    onSetCodecPriority: (CodecPriority) -> Unit,
    onSetCodec: (AudioCodec) -> Unit,
    onLinkCompanion: () -> Unit,
    onRequestShizuku: () -> Unit,
    onBack: () -> Unit
) {
    var activeInfoTopic by remember { mutableStateOf<ConnectionInfoTopic?>(null) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back",
                        tint = TechnicsColors.TextPrimary
                    )
                }
                Text(
                    "Connection Mode",
                    color = TechnicsColors.TextPrimary,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }

        // Top in-place info banner when any (i) button is tapped
        item {
            AnimatedVisibility(visible = activeInfoTopic != null) {
                activeInfoTopic?.let { topic ->
                    Surface(
                        color = Color(0xFF28261E),
                        shape = RoundedCornerShape(4.dp),
                        border = BorderStroke(1.dp, TechnicsColors.Gold),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    topic.title,
                                    color = TechnicsColors.Gold,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                IconButton(
                                    onClick = { activeInfoTopic = null },
                                    modifier = Modifier.size(24.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = "Dismiss",
                                        tint = TechnicsColors.TextSecondary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                            Spacer(Modifier.height(6.dp))
                            Text(
                                topic.body,
                                color = TechnicsColors.TextPrimary,
                                fontSize = 12.sp,
                                lineHeight = 18.sp
                            )
                        }
                    }
                }
            }
        }

        if (!hasBtPermission || connectionState !is ConnectionState.Connected) {
            item {
                Surface(
                    color = TechnicsColors.CardSurface,
                    shape = RoundedCornerShape(4.dp),
                    border = BorderStroke(1.dp, TechnicsColors.CardBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val msg = if (!hasBtPermission) {
                            "Bluetooth permission required"
                        } else {
                            (connectionState as? ConnectionState.Error)?.message
                                ?: "Tap Connect to sync with EAH-AZ80"
                        }
                        Text(
                            msg,
                            color = TechnicsColors.TextSecondary,
                            fontSize = 12.sp,
                            modifier = Modifier.weight(1f).padding(end = 8.dp)
                        )
                        OutlinedButton(
                            onClick = if (!hasBtPermission) onRequestBtPermission else onConnect,
                            border = BorderStroke(1.dp, TechnicsColors.CardBorder),
                            shape = RoundedCornerShape(4.dp)
                        ) {
                            Text(
                                if (!hasBtPermission) "Grant" else "Connect",
                                color = TechnicsColors.TextPrimary,
                                fontSize = 12.sp
                            )
                        }
                    }
                }
            }
        }

        // Sub-section 1: Delay Mode
        item {
            Surface(
                color = TechnicsColors.CardSurface,
                shape = RoundedCornerShape(4.dp),
                border = BorderStroke(1.dp, TechnicsColors.CardBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    SectionHeaderWithInfo(
                        title = "Delay Mode",
                        status = currentMode?.label ?: "Unknown",
                        highlightStatus = currentMode == LatencyMode.LOW_LATENCY,
                        onInfoClick = {
                            activeInfoTopic = if (activeInfoTopic == ConnectionInfoTopic.DELAY_MODE) null
                            else ConnectionInfoTopic.DELAY_MODE
                        }
                    )
                    Spacer(Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        ModeOptionButton(
                            label = "Automatic",
                            selected = currentMode == LatencyMode.NORMAL,
                            onClick = { onSetMode(LatencyMode.NORMAL) },
                            modifier = Modifier.weight(1f)
                        )
                        ModeOptionButton(
                            label = "Stable Audio",
                            selected = currentMode == LatencyMode.SUPPRESS_INTERRUPTIONS,
                            onClick = { onSetMode(LatencyMode.SUPPRESS_INTERRUPTIONS) },
                            modifier = Modifier.weight(1f)
                        )
                        ModeOptionButton(
                            label = "Low Latency",
                            selected = currentMode == LatencyMode.LOW_LATENCY,
                            onClick = { onSetMode(LatencyMode.LOW_LATENCY) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }

        // Sub-section 2: Connection Priority (Manual only, no forced default)
        item {
            Surface(
                color = TechnicsColors.CardSurface,
                shape = RoundedCornerShape(4.dp),
                border = BorderStroke(1.dp, TechnicsColors.CardBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    SectionHeaderWithInfo(
                        title = "Connection Priority",
                        status = currentCodecPriority?.label ?: "Not Synced",
                        highlightStatus = currentCodecPriority == CodecPriority.SOUND_QUALITY,
                        onInfoClick = {
                            activeInfoTopic =
                                if (activeInfoTopic == ConnectionInfoTopic.CONNECTION_PRIORITY) null
                                else ConnectionInfoTopic.CONNECTION_PRIORITY
                        }
                    )
                    Spacer(Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ModeOptionButton(
                            label = "Prioritize Connectivity",
                            selected = currentCodecPriority == CodecPriority.CONNECTIVITY,
                            onClick = { onSetCodecPriority(CodecPriority.CONNECTIVITY) },
                            modifier = Modifier.weight(1f)
                        )
                        ModeOptionButton(
                            label = "Prioritize Sound Quality",
                            selected = currentCodecPriority == CodecPriority.SOUND_QUALITY ||
                                currentCodecPriority == CodecPriority.LDAC_PRIORITY,
                            onClick = {
                                if (currentCodecPriority != CodecPriority.LDAC_PRIORITY) {
                                    onSetCodecPriority(CodecPriority.SOUND_QUALITY)
                                }
                            },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    HorizontalDivider(color = TechnicsColors.Divider)
                    Spacer(Modifier.height(10.dp))
                    val ldacEnabled = currentCodecPriority == CodecPriority.LDAC_PRIORITY
                    val canToggleLdac = currentCodecPriority == CodecPriority.SOUND_QUALITY ||
                        currentCodecPriority == CodecPriority.LDAC_PRIORITY
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(
                                "Enable LDAC",
                                color = if (canToggleLdac) TechnicsColors.TextPrimary else TechnicsColors.TextDisabled,
                                fontSize = 14.sp
                            )
                            Text(
                                "Requires Prioritize Sound Quality",
                                color = TechnicsColors.TextSecondary,
                                fontSize = 11.sp
                            )
                        }
                        Switch(
                            checked = ldacEnabled,
                            enabled = canToggleLdac,
                            onCheckedChange = { enable ->
                                onSetCodecPriority(
                                    if (enable) CodecPriority.LDAC_PRIORITY else CodecPriority.SOUND_QUALITY
                                )
                            },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color.Black,
                                checkedTrackColor = TechnicsColors.Gold
                            )
                        )
                    }
                }
            }
        }

        // Sub-section 3: Bluetooth Codec (Android-side via Shizuku)
        item {
            Surface(
                color = TechnicsColors.CardSurface,
                shape = RoundedCornerShape(4.dp),
                border = BorderStroke(1.dp, TechnicsColors.CardBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    SectionHeaderWithInfo(
                        title = "Bluetooth Codec",
                        status = activeCodec?.label ?: "Direct",
                        highlightStatus = activeCodec == AudioCodec.LDAC,
                        onInfoClick = {
                            activeInfoTopic =
                                if (activeInfoTopic == ConnectionInfoTopic.BLUETOOTH_CODEC) null
                                else ConnectionInfoTopic.BLUETOOTH_CODEC
                        }
                    )
                    Spacer(Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        AudioCodec.entries.forEach { codec ->
                            val isAvailable = codec in availableCodecs
                            ModeOptionButton(
                                label = codec.label,
                                selected = activeCodec == codec,
                                enabled = isAvailable,
                                onClick = { onSetCodec(codec) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    if (!companionAssociated && directAccessBlocked && !shizukuGranted) {
                        Spacer(Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Link EAH-AZ80 via Android Companion Device to unlock native codec switching (no root/Shizuku)",
                                color = TechnicsColors.TextSecondary,
                                fontSize = 12.sp,
                                modifier = Modifier.weight(1f).padding(end = 8.dp)
                            )
                            OutlinedButton(
                                onClick = onLinkCompanion,
                                border = BorderStroke(1.dp, TechnicsColors.Gold),
                                shape = RoundedCornerShape(4.dp)
                            ) {
                                Text("Link AZ80", color = TechnicsColors.Gold, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
        }

        item { Spacer(Modifier.height(12.dp)) }
    }
}

@Composable
private fun SectionHeaderWithInfo(
    title: String,
    status: String,
    highlightStatus: Boolean,
    onInfoClick: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(text = title, color = TechnicsColors.TextPrimary, fontSize = 16.sp)
            IconButton(onClick = onInfoClick, modifier = Modifier.size(30.dp)) {
                Icon(
                    imageVector = Icons.Default.Info,
                    contentDescription = "$title Info",
                    tint = TechnicsColors.TextSecondary,
                    modifier = Modifier.size(17.dp)
                )
            }
        }
        Text(
            text = status,
            color = TechnicsColors.TextSecondary,
            fontSize = 12.sp
        )
    }
}

@Composable
private fun ModeOptionButton(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.height(38.dp),
        contentPadding = PaddingValues(horizontal = 6.dp),
        shape = RoundedCornerShape(4.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = if (selected) TechnicsColors.Gold else Color(0xFF2B2B2B),
            contentColor = if (selected) Color.Black else TechnicsColors.TextPrimary,
            disabledContainerColor = Color(0xFF1A1A1A),
            disabledContentColor = TechnicsColors.TextDisabled
        ),
        border = if (selected) null else BorderStroke(
            1.dp,
            if (enabled) TechnicsColors.CardBorder else Color(0xFF262626)
        )
    ) {
        Text(
            text = label,
            fontSize = 11.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1
        )
    }
}

@Composable
private fun TechnicsMenuCard(
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    Surface(
        color = TechnicsColors.CardSurface,
        shape = RoundedCornerShape(4.dp),
        border = BorderStroke(1.dp, TechnicsColors.CardBorder),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(title, color = TechnicsColors.TextPrimary, fontSize = 16.sp)
                Spacer(Modifier.height(6.dp))
                Text(
                    subtitle,
                    color = TechnicsColors.TextSecondary,
                    fontSize = 13.sp,
                    textAlign = TextAlign.Start
                )
            }
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = TechnicsColors.TextSecondary
            )
        }
    }
}

@Composable
private fun BatteryReadoutRow(batteryInfo: BatteryInfo, agentIsRight: Boolean?) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        BatteryColumn(
            labelPrefix = "L",
            percent = batteryInfo.left,
            isMain = agentIsRight == false,
            modifier = Modifier.weight(1f)
        )
        Box(
            modifier = Modifier
                .width(1.dp)
                .fillMaxHeight()
                .background(TechnicsColors.Divider)
        )
        BatteryColumn(
            labelPrefix = null,
            percent = batteryInfo.case,
            isMain = false,
            modifier = Modifier.weight(1f)
        )
        Box(
            modifier = Modifier
                .width(1.dp)
                .fillMaxHeight()
                .background(TechnicsColors.Divider)
        )
        BatteryColumn(
            labelSuffix = "R",
            percent = batteryInfo.right,
            isMain = agentIsRight == true,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun BatteryColumn(
    percent: Int?,
    modifier: Modifier = Modifier,
    labelPrefix: String? = null,
    labelSuffix: String? = null,
    isMain: Boolean = false
) {
    val barColor = when {
        percent == null -> TechnicsColors.TextSecondary
        percent >= 60 -> TechnicsColors.BatteryGreen
        percent >= 21 -> TechnicsColors.BatteryYellow
        else -> TechnicsColors.BatteryRed
    }
    val labelColor = if (isMain) TechnicsColors.Gold else TechnicsColors.TextSecondary
    val labelWeight = if (isMain) FontWeight.Bold else FontWeight.Normal
    Column(
        modifier = modifier.padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (labelPrefix != null) {
                Text(labelPrefix, color = labelColor, fontSize = 13.sp, fontWeight = labelWeight)
            }
            Canvas(modifier = Modifier.size(width = 22.dp, height = 12.dp)) {
                val bodyW = size.width - 3.dp.toPx()
                drawRoundRect(
                    color = TechnicsColors.TextSecondary,
                    topLeft = Offset.Zero,
                    size = Size(bodyW, size.height),
                    cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx()),
                    style = Stroke(width = 1.2.dp.toPx())
                )
                drawRect(
                    color = TechnicsColors.TextSecondary,
                    topLeft = Offset(bodyW, size.height * 0.28f),
                    size = Size(2.5.dp.toPx(), size.height * 0.44f)
                )
                val fillFraction = ((percent ?: 0) / 100f).coerceIn(0f, 1f)
                if (percent != null && fillFraction > 0f) {
                    val pad = 2.dp.toPx()
                    drawRect(
                        color = barColor,
                        topLeft = Offset(pad, pad),
                        size = Size((bodyW - pad * 2) * fillFraction, size.height - pad * 2)
                    )
                }
            }
            if (labelSuffix != null) {
                Text(labelSuffix, color = labelColor, fontSize = 13.sp, fontWeight = labelWeight)
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = percent?.let { "$it%" } ?: "--%",
            color = TechnicsColors.TextPrimary,
            fontSize = 16.sp
        )
    }
}

@Composable
private fun Az80HeroIllustration(modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Image(
            painter = painterResource(id = R.drawable.az80_blk_l),
            contentDescription = "Left Earbud",
            contentScale = ContentScale.Fit,
            modifier = Modifier.weight(1f).fillMaxHeight().padding(horizontal = 4.dp)
        )
        Image(
            painter = painterResource(id = R.drawable.az80_blk_c),
            contentDescription = "Charging Case",
            contentScale = ContentScale.Fit,
            modifier = Modifier.weight(0.85f).fillMaxHeight().padding(horizontal = 4.dp, vertical = 14.dp)
        )
        Image(
            painter = painterResource(id = R.drawable.az80_blk_r),
            contentDescription = "Right Earbud",
            contentScale = ContentScale.Fit,
            modifier = Modifier.weight(1f).fillMaxHeight().padding(horizontal = 4.dp)
        )
    }
}

@Composable
private fun AutomaticModeChangeScreen(
    settings: Az80Settings,
    onAutoSwitchChange: (Boolean) -> Unit,
    onAutoCodecChange: (Boolean) -> Unit,
    onEnterDelayChange: (Long) -> Unit,
    onExitDelayChange: (Long) -> Unit,
    onWindowChange: (Long) -> Unit,
    onOpenAppRules: () -> Unit,
    onBack: () -> Unit
) {
    val switchColors = SwitchDefaults.colors(
        checkedThumbColor = Color.Black,
        checkedTrackColor = TechnicsColors.Gold
    )
    val sliderColors = SliderDefaults.colors(
        thumbColor = TechnicsColors.Gold,
        activeTrackColor = TechnicsColors.Gold,
        inactiveTrackColor = TechnicsColors.CardBorder
    )

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back",
                        tint = TechnicsColors.TextPrimary
                    )
                }
                Text(
                    "Automatic Mode Change",
                    color = TechnicsColors.TextPrimary,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }

        item {
            Surface(
                color = TechnicsColors.CardSurface,
                shape = RoundedCornerShape(4.dp),
                border = BorderStroke(1.dp, TechnicsColors.CardBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    SettingSwitchRow(
                        title = "Auto-Switch Delay Mode",
                        subtitle = "Applies per-app Delay Mode rules when open; otherwise uses your Connection Mode setting",
                        checked = settings.autoSwitchEnabled,
                        onCheckedChange = onAutoSwitchChange,
                        colors = switchColors
                    )
                    HorizontalDivider(color = TechnicsColors.Divider)
                    SettingSwitchRow(
                        title = "Auto-Switch Bluetooth Codec",
                        subtitle = "Applies per-app SBC / AAC / LDAC rules when open (after linking AZ80)",
                        checked = settings.autoCodecEnabled,
                        onCheckedChange = onAutoCodecChange,
                        colors = switchColors
                    )
                }
            }
        }

        item {
            Surface(
                color = TechnicsColors.CardSurface,
                shape = RoundedCornerShape(4.dp),
                border = BorderStroke(1.dp, TechnicsColors.CardBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        "Enter Delay (→ Custom Mode): ${settings.debounceMs} ms",
                        color = TechnicsColors.TextPrimary,
                        fontSize = 14.sp
                    )
                    Slider(
                        value = settings.debounceMs.toFloat(),
                        onValueChange = { onEnterDelayChange((it / 100f).roundToLong() * 100L) },
                        valueRange = 300f..3000f,
                        colors = sliderColors
                    )

                    Text(
                        "Exit Delay (→ Default Mode): ${settings.exitBufferMs} ms",
                        color = TechnicsColors.TextPrimary,
                        fontSize = 14.sp
                    )
                    Slider(
                        value = settings.exitBufferMs.toFloat(),
                        onValueChange = { onExitDelayChange((it / 100f).roundToLong() * 100L) },
                        valueRange = 300f..3000f,
                        colors = sliderColors
                    )

                    Text(
                        "Switch Limit Window: ${settings.rateLimitWindowMs / 1000L} s",
                        color = TechnicsColors.TextPrimary,
                        fontSize = 14.sp
                    )
                    Slider(
                        value = settings.rateLimitWindowMs.toFloat(),
                        onValueChange = { onWindowChange((it / 1000f).roundToLong() * 1000L) },
                        valueRange = 1000f..30000f,
                        colors = sliderColors
                    )
                }
            }
        }

        item {
            val configuredCount = (settings.automaticPackages +
                settings.lowLatencyPackages +
                settings.stableAudioPackages +
                settings.sbcPackages +
                settings.aacPackages +
                settings.ldacPackages +
                settings.forceReapplyPackages).size
            TechnicsMenuCard(
                title = "Configure Apps",
                subtitle = "$configuredCount apps with custom config",
                onClick = onOpenAppRules
            )
        }
    }
}

@Composable
private fun AppRulesScreen(
    installedApps: List<InstalledApp>,
    automaticPackages: Set<String>,
    lowLatencyPackages: Set<String>,
    stableAudioPackages: Set<String>,
    sbcPackages: Set<String>,
    aacPackages: Set<String>,
    ldacPackages: Set<String>,
    forceReapplyPackages: Set<String>,
    autoCodecEnabled: Boolean,
    availableCodecs: Set<AudioCodec>,
    searchQuery: String,
    onSearchChange: (String) -> Unit,
    onModeSelected: (String, LatencyMode?) -> Unit,
    onCodecSelected: (String, AudioCodec?) -> Unit,
    onForceReapplyChanged: (String, Boolean) -> Unit,
    onBack: () -> Unit
) {
    val filteredApps = remember(
        installedApps,
        automaticPackages,
        lowLatencyPackages,
        stableAudioPackages,
        sbcPackages,
        aacPackages,
        ldacPackages,
        forceReapplyPackages,
        searchQuery
    ) {
        installedApps
            .filter {
                searchQuery.isBlank() ||
                    it.label.contains(searchQuery, ignoreCase = true) ||
                    it.packageName.contains(searchQuery, ignoreCase = true)
            }
            .sortedWith(
                compareByDescending<InstalledApp> {
                    it.packageName in automaticPackages ||
                        it.packageName in lowLatencyPackages ||
                        it.packageName in stableAudioPackages ||
                        it.packageName in sbcPackages ||
                        it.packageName in aacPackages ||
                        it.packageName in ldacPackages ||
                        it.packageName in forceReapplyPackages
                }.thenBy { it.label.lowercase() }
            )
    }

    var showRecalculateInfo by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back",
                    tint = TechnicsColors.TextPrimary
                )
            }
            Text(
                "App Connection Rules",
                color = TechnicsColors.TextPrimary,
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
        AnimatedVisibility(visible = showRecalculateInfo) {
            Surface(
                color = Color(0xFF23252A),
                shape = RoundedCornerShape(4.dp),
                border = BorderStroke(1.dp, TechnicsColors.Gold.copy(alpha = 0.6f)),
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "Recalculate Buffer on Open",
                            color = TechnicsColors.Gold,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        IconButton(
                            onClick = { showRecalculateInfo = false },
                            modifier = Modifier.size(24.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Dismiss",
                                tint = TechnicsColors.TextSecondary,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Recalculating on open minimizes the earbuds' delay for a short period until automatic buffer changes are applied. If you want real game mode, Low Latency mode is better; otherwise, this is enough for daily gaming.",
                        color = TechnicsColors.TextPrimary,
                        fontSize = 13.sp,
                        lineHeight = 18.sp
                    )
                }
            }
        }
        OutlinedTextField(
            value = searchQuery,
            onValueChange = onSearchChange,
            label = { Text("Search installed apps") },
            singleLine = true,
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = TechnicsColors.Gold,
                unfocusedBorderColor = TechnicsColors.CardBorder,
                focusedTextColor = TechnicsColors.TextPrimary,
                unfocusedTextColor = TechnicsColors.TextPrimary,
                focusedLabelColor = TechnicsColors.Gold,
                unfocusedLabelColor = TechnicsColors.TextSecondary
            ),
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(8.dp))
        LazyColumn(modifier = Modifier.fillMaxSize()) {
            items(filteredApps, key = { it.packageName }) { item ->
                val appMode: LatencyMode? = when (item.packageName) {
                    in lowLatencyPackages -> LatencyMode.LOW_LATENCY
                    in stableAudioPackages -> LatencyMode.SUPPRESS_INTERRUPTIONS
                    in automaticPackages -> LatencyMode.NORMAL
                    else -> null
                }
                val appCodec = when (item.packageName) {
                    in ldacPackages -> AudioCodec.LDAC
                    in aacPackages -> AudioCodec.AAC
                    in sbcPackages -> AudioCodec.SBC
                    else -> null
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        if (item.icon != null) {
                            Image(
                                bitmap = item.icon,
                                contentDescription = item.label,
                                modifier = Modifier.size(36.dp)
                            )
                            Spacer(Modifier.width(12.dp))
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(item.label, color = TechnicsColors.TextPrimary, fontSize = 15.sp)
                            Text(item.packageName, color = TechnicsColors.TextSecondary, fontSize = 12.sp)
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Text("Delay Mode:", color = TechnicsColors.TextSecondary, fontSize = 12.sp)
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        ModeOptionButton(
                            label = "Default",
                            selected = appMode == null,
                            onClick = { onModeSelected(item.packageName, null) },
                            modifier = Modifier.weight(1f)
                        )
                        ModeOptionButton(
                            label = "Automatic",
                            selected = appMode == LatencyMode.NORMAL,
                            onClick = { onModeSelected(item.packageName, LatencyMode.NORMAL) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        ModeOptionButton(
                            label = "Stable Audio",
                            selected = appMode == LatencyMode.SUPPRESS_INTERRUPTIONS,
                            onClick = { onModeSelected(item.packageName, LatencyMode.SUPPRESS_INTERRUPTIONS) },
                            modifier = Modifier.weight(1f)
                        )
                        ModeOptionButton(
                            label = "Low Latency",
                            selected = appMode == LatencyMode.LOW_LATENCY,
                            onClick = { onModeSelected(item.packageName, LatencyMode.LOW_LATENCY) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Text("Bluetooth Codec:", color = TechnicsColors.TextSecondary, fontSize = 12.sp)
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        ModeOptionButton(
                            label = "Default",
                            selected = appCodec == null,
                            onClick = { onCodecSelected(item.packageName, null) },
                            modifier = Modifier.weight(1f)
                        )
                        AudioCodec.entries.forEach { codec ->
                            ModeOptionButton(
                                label = codec.label,
                                selected = appCodec == codec,
                                enabled = codec in availableCodecs,
                                onClick = { onCodecSelected(item.packageName, codec) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    "Recalculate Buffer on Open",
                                    color = TechnicsColors.TextPrimary,
                                    fontSize = 13.sp
                                )
                                IconButton(
                                    onClick = { showRecalculateInfo = !showRecalculateInfo },
                                    modifier = Modifier.size(20.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Info,
                                        contentDescription = "Recalculate Buffer on Open Info",
                                        tint = TechnicsColors.TextSecondary,
                                        modifier = Modifier.size(15.dp)
                                    )
                                }
                            }
                            Text(
                                "Always re-apply delay mode when opening this app",
                                color = TechnicsColors.TextSecondary,
                                fontSize = 11.sp
                            )
                        }
                        Switch(
                            checked = item.packageName in forceReapplyPackages,
                            onCheckedChange = { onForceReapplyChanged(item.packageName, it) },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color.Black,
                                checkedTrackColor = TechnicsColors.Gold
                            )
                        )
                    }
                }
                HorizontalDivider(color = TechnicsColors.Divider)
            }
        }
    }
}

@Composable
private fun SettingsTab(
    settings: Az80Settings,
    onShowNotificationChange: (Boolean) -> Unit,
    onAutoRoleSwitchChange: (Boolean) -> Unit
) {
    val switchColors = SwitchDefaults.colors(
        checkedThumbColor = Color.Black,
        checkedTrackColor = TechnicsColors.Gold
    )
    var showBatteryBalanceInfo by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Spacer(Modifier.height(12.dp))
            Text(
                "Settings",
                color = TechnicsColors.TextPrimary,
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold
            )
        }

        item {
            AnimatedVisibility(visible = showBatteryBalanceInfo) {
                Surface(
                    color = Color(0xFF23252A),
                    shape = RoundedCornerShape(4.dp),
                    border = BorderStroke(1.dp, TechnicsColors.Gold.copy(alpha = 0.6f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "Balance Earbud Battery",
                                color = TechnicsColors.Gold,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            IconButton(
                                onClick = { showBatteryBalanceInfo = false },
                                modifier = Modifier.size(24.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Dismiss",
                                    tint = TechnicsColors.TextSecondary,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "One earbud acts as the Primary (Agent) and handles the direct Bluetooth link to your phone while relaying audio to the other bud, so it drains faster. When the primary bud drops more than 10% below the secondary bud, enabling this automatically transfers the primary role to the higher-battery earbud so both buds drain evenly and last longer together.",
                            color = TechnicsColors.TextPrimary,
                            fontSize = 13.sp,
                            lineHeight = 18.sp
                        )
                    }
                }
            }
        }

        item {
            Surface(
                color = TechnicsColors.CardSurface,
                shape = RoundedCornerShape(4.dp),
                border = BorderStroke(1.dp, TechnicsColors.CardBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    SettingSwitchRow(
                        title = "Show Mode Notification",
                        subtitle = "Show an active background notification with the current mode and codec",
                        checked = settings.showNotification,
                        onCheckedChange = onShowNotificationChange,
                        colors = switchColors
                    )
                    HorizontalDivider(color = TechnicsColors.Divider)
                    SettingSwitchRow(
                        title = "Balance Earbud Battery",
                        subtitle = "Save uneven drain by swapping primary earbud when battery gap > 10%",
                        checked = settings.autoRoleSwitch,
                        onCheckedChange = onAutoRoleSwitchChange,
                        colors = switchColors,
                        onInfoClick = { showBatteryBalanceInfo = !showBatteryBalanceInfo }
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    colors: androidx.compose.material3.SwitchColors,
    onInfoClick: (() -> Unit)? = null
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(title, color = TechnicsColors.TextPrimary, fontSize = 15.sp)
                if (onInfoClick != null) {
                    IconButton(onClick = onInfoClick, modifier = Modifier.size(24.dp)) {
                        Icon(
                            imageVector = Icons.Default.Info,
                            contentDescription = "$title Info",
                            tint = TechnicsColors.TextSecondary,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
            Text(subtitle, color = TechnicsColors.TextSecondary, fontSize = 12.sp)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange, colors = colors)
    }
}

private fun isAccessibilityServiceEnabled(context: Context): Boolean {
    val expected = ComponentName(context, AppMonitorService::class.java).flattenToString()
    val enabled = Settings.Secure.getString(
        context.contentResolver,
        Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
    ) ?: return false
    val splitter = TextUtils.SimpleStringSplitter(':')
    splitter.setString(enabled)
    while (splitter.hasNext()) {
        if (splitter.next().equals(expected, ignoreCase = true)) {
            return true
        }
    }
    return false
}

@SuppressLint("QueryPermissionsNeeded")
private fun loadLaunchableApps(context: Context): List<InstalledApp> {
    val pm = context.packageManager
    val launcherIntent = Intent(Intent.ACTION_MAIN).apply {
        addCategory(Intent.CATEGORY_LAUNCHER)
    }
    val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        pm.queryIntentActivities(launcherIntent, PackageManager.ResolveInfoFlags.of(0))
    } else {
        @Suppress("DEPRECATION")
        pm.queryIntentActivities(launcherIntent, 0)
    }
    return resolved
        .map {
            val icon = runCatching {
                it.loadIcon(pm).toBitmap(width = 72, height = 72).asImageBitmap()
            }.getOrNull()
            InstalledApp(
                label = it.loadLabel(pm).toString(),
                packageName = it.activityInfo.packageName,
                icon = icon
            )
        }
        .distinctBy { it.packageName }
        .filter { it.packageName != context.packageName }
}
