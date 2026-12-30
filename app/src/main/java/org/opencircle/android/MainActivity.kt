package org.opencircle.android

import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.Map
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import org.opencircle.android.ui.dashboard.DashboardScreen
import org.opencircle.android.ui.login.LoadingCirclesOverlay
import org.opencircle.android.ui.login.LoginViewModel
import org.opencircle.android.ui.login.WelcomeLoginScreen
import org.opencircle.android.ui.theme.OpenCircleTheme
import org.opencircle.authentication.ui.Life360WebLoginScreen
import org.opencircle.circles.CirclesScreen
import org.opencircle.circles.PlacesScreen
import org.opencircle.core.model.UserPreferences
import org.opencircle.location.sharing.BackgroundReadinessHelper
import org.opencircle.location.sharing.LocationSharingService
import org.opencircle.location.sync.CircleSyncCoordinator
import org.opencircle.maps.MapScreen
import org.opencircle.members.LocationHistoryScreen
import org.opencircle.members.MemberDetailScreen
import org.opencircle.members.MembersScreen
import org.opencircle.network.update.AppUpdateManager
import org.opencircle.notifications.ui.NotificationsScreen
import org.opencircle.settings.SettingsScreen
import org.opencircle.storage.prefs.UserPreferencesRepository
import javax.inject.Inject

private object Routes {
    const val WELCOME = "welcome"
    const val LOGIN_WEB = "login/web"
    const val DASHBOARD = "dashboard"
    const val MAP = "map"
    const val MAP_FOCUS = "map?memberId={memberId}&lat={lat}&lon={lon}"
    const val MEMBERS = "members"
    const val MEMBER_DETAIL = "member/{memberId}"
    const val HISTORY = "history?memberId={memberId}"
    const val PLACES = "places"
    const val CIRCLES = "circles"
    const val NOTIFICATIONS = "notifications"
    const val SETTINGS = "settings"
}

private data class NavTab(val route: String, val label: String, val icon: ImageVector)

private val bottomTabs = listOf(
    NavTab(Routes.DASHBOARD, "Home", Icons.Outlined.Dashboard),
    NavTab(Routes.MAP, "Map", Icons.Outlined.Map),
    NavTab(Routes.MEMBERS, "Members", Icons.Outlined.Groups),
    NavTab(Routes.PLACES, "Places", Icons.Outlined.Place),
    NavTab(Routes.SETTINGS, "Settings", Icons.Outlined.Settings)
)

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject
    lateinit var preferencesRepository: UserPreferencesRepository

    @Inject
    lateinit var syncCoordinator: CircleSyncCoordinator

    @Inject
    lateinit var updateManager: AppUpdateManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val prefsOrNull by preferencesRepository.preferencesFlow
                .collectAsStateWithLifecycle(initialValue = null)
            val prefs = prefsOrNull

            OpenCircleTheme(
                themeMode = prefs?.themeMode ?: UserPreferences().themeMode,
                dynamicColors = prefs?.dynamicColors ?: true
            ) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    when {
                        prefs == null -> {
                            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator()
                            }
                        }
                        !prefs.privacyConsentAccepted -> {
                            OnboardingNav()
                        }
                        else -> {
                            OpenCircleRootNav(
                                syncCoordinator = syncCoordinator,
                                updateManager = updateManager,
                                prefs = prefs
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun OnboardingNav() {
    val navController = rememberNavController()
    val context = LocalContext.current

    NavHost(
        navController = navController,
        startDestination = Routes.WELCOME
    ) {
        composable(Routes.WELCOME) {
            val loginVm: LoginViewModel = hiltViewModel()
            WelcomeLoginScreen(
                viewModel = loginVm,
                onLoginWithLife360 = { navController.navigate(Routes.LOGIN_WEB) }
            )
        }
        composable(Routes.LOGIN_WEB) {
            val loginVm: LoginViewModel = hiltViewModel()
            val state by loginVm.uiState.collectAsStateWithLifecycle()
            Box(modifier = Modifier.fillMaxSize()) {
                Life360WebLoginScreen(
                    onTokenCaptured = { token, source ->
                        loginVm.onTokenCaptured(token, source)
                    },
                    onCancel = { navController.popBackStack() },
                    onUnsupported = {
                        Toast.makeText(
                            context,
                            "This device's WebView is too old — please use manual token",
                            Toast.LENGTH_LONG
                        ).show()
                        navController.popBackStack()
                    }
                )
                if (state.isWorking) {
                    LoadingCirclesOverlay()
                }
                state.error?.let { err ->
                    AlertDialog(
                        onDismissRequest = { loginVm.clearError() },
                        title = { Text("Sign-in issue") },
                        text = { Text(err) },
                        confirmButton = {
                            TextButton(onClick = {
                                loginVm.clearError()
                                navController.popBackStack()
                            }) { Text("Back") }
                        }
                    )
                }
            }
        }
    }
}

private fun navigateToTopLevelTab(navController: NavHostController, route: String) {
    if (route == Routes.DASHBOARD) {
        val popped = navController.popBackStack(Routes.DASHBOARD, inclusive = false)
        if (!popped) {
            navController.navigate(Routes.DASHBOARD) {
                popUpTo(navController.graph.findStartDestination().id) { inclusive = true }
                launchSingleTop = true
            }
        }
    } else {
        navController.navigate(route) {
            popUpTo(Routes.DASHBOARD) {
                inclusive = false
                saveState = false
            }
            launchSingleTop = true
            restoreState = false
        }
    }
}

@Composable
private fun OpenCircleRootNav(
    syncCoordinator: CircleSyncCoordinator,
    updateManager: AppUpdateManager,
    prefs: UserPreferences
) {
    val navController = rememberNavController()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val backStack by navController.currentBackStackEntryAsState()
    val currentRoute = backStack?.destination?.route
    val latestRoute by rememberUpdatedState(currentRoute)
    val latestPrefs by rememberUpdatedState(prefs)

    // Best-practice automatic GitHub Release update check (respects 4h cooldown & user toggle)
    LaunchedEffect(Unit) {
        updateManager.checkForUpdates(force = false)
    }

    // Ensure foreground sharing service is running when the user returns to the app
    LaunchedEffect(lifecycleOwner, prefs.shareOwnLocation) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            if (prefs.shareOwnLocation &&
                BackgroundReadinessHelper.check(context).hasForegroundLocation &&
                !LocationSharingService.isRunning.get()
            ) {
                runCatching { LocationSharingService.start(context) }
            }
        }
    }

    // Immediate foreground sync + Smart Real-Time wake + adaptive screen-aware polling
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            syncCoordinator.syncIfStale(maxAgeMillis = 8_000L)
            if (latestPrefs.smartRealTimeWakeEnabled) {
                val woke = syncCoordinator.wakeActiveCircleIfDue()
                if (woke) {
                    delay(4_000L)
                    syncCoordinator.syncAll(postSystemNotifications = true)
                }
            }
            while (isActive) {
                val route = latestRoute
                val isMapVisible = route == Routes.MAP || route?.startsWith("map") == true
                val isPrimaryScreen = route == Routes.DASHBOARD ||
                    route == Routes.MEMBERS ||
                    route?.startsWith("member/") == true
                val waitMs = syncCoordinator.recommendedForegroundIntervalMillis(
                    isMapVisible = isMapVisible,
                    isPrimaryScreen = isPrimaryScreen,
                    configuredSeconds = latestPrefs.foregroundSyncIntervalSeconds
                )
                delay(waitMs)
                if (isMapVisible && latestPrefs.smartRealTimeWakeEnabled) {
                    syncCoordinator.wakeActiveCircleIfDue(minCooldownMs = 90_000L)
                }
                syncCoordinator.syncActiveCircleFast(postSystemNotifications = true)
            }
        }
    }

    // Wake and refresh immediately whenever navigating onto the live Map
    LaunchedEffect(currentRoute) {
        if (currentRoute == Routes.MAP || currentRoute?.startsWith("map") == true) {
            if (latestPrefs.smartRealTimeWakeEnabled) {
                syncCoordinator.wakeActiveCircleIfDue(minCooldownMs = 90_000L)
            }
            syncCoordinator.syncIfStale(maxAgeMillis = 5_000L)
        }
    }

    val showBottomBar = bottomTabs.any { tab ->
        currentRoute == tab.route || (tab.route == Routes.MAP && currentRoute?.startsWith("map") == true)
    }

    Scaffold(
        bottomBar = {
            if (showBottomBar) {
                NavigationBar {
                    bottomTabs.forEach { tab ->
                        val selected = currentRoute == tab.route ||
                            (tab.route == Routes.MAP && currentRoute?.startsWith("map") == true)
                        NavigationBarItem(
                            selected = selected,
                            onClick = { navigateToTopLevelTab(navController, tab.route) },
                            icon = { Icon(tab.icon, contentDescription = tab.label) },
                            label = { Text(tab.label) }
                        )
                    }
                }
            }
        }
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = Routes.DASHBOARD,
            modifier = Modifier.padding(innerPadding)
        ) {
            composable(Routes.DASHBOARD) {
                DashboardScreen(
                    onOpenMap = { navigateToTopLevelTab(navController, Routes.MAP) },
                    onOpenCircles = { navController.navigate(Routes.CIRCLES) },
                    onOpenPlaces = { navigateToTopLevelTab(navController, Routes.PLACES) },
                    onOpenHistory = { navController.navigate("history") },
                    onOpenNotifications = { navController.navigate(Routes.NOTIFICATIONS) },
                    onOpenSettings = { navigateToTopLevelTab(navController, Routes.SETTINGS) },
                    onOpenLogin = { navController.navigate(Routes.LOGIN_WEB) },
                    onOpenMemberDetail = { id -> navController.navigate("member/$id") }
                )
            }
            composable(
                route = Routes.MAP_FOCUS,
                arguments = listOf(
                    navArgument("memberId") {
                        type = NavType.StringType
                        nullable = true
                        defaultValue = null
                    },
                    navArgument("lat") {
                        type = NavType.StringType
                        nullable = true
                        defaultValue = null
                    },
                    navArgument("lon") {
                        type = NavType.StringType
                        nullable = true
                        defaultValue = null
                    }
                )
            ) { entry ->
                MapScreen(
                    focusMemberId = entry.arguments?.getString("memberId"),
                    focusLat = entry.arguments?.getString("lat")?.toDoubleOrNull(),
                    focusLon = entry.arguments?.getString("lon")?.toDoubleOrNull(),
                    onOpenMemberDetail = { id -> navController.navigate("member/$id") },
                    onOpenHistory = { id -> navController.navigate("history?memberId=$id") }
                )
            }
            composable(Routes.MAP) {
                MapScreen(
                    focusMemberId = null,
                    onOpenMemberDetail = { id -> navController.navigate("member/$id") },
                    onOpenHistory = { id -> navController.navigate("history?memberId=$id") }
                )
            }
            composable(Routes.MEMBERS) {
                MembersScreen(
                    onOpenMemberDetail = { id -> navController.navigate("member/$id") }
                )
            }
            composable(
                route = Routes.MEMBER_DETAIL,
                arguments = listOf(navArgument("memberId") { type = NavType.StringType })
            ) {
                MemberDetailScreen(
                    onBack = { navController.popBackStack() },
                    onOpenMap = { id -> navController.navigate("map?memberId=$id") },
                    onOpenHistory = { id -> navController.navigate("history?memberId=$id") }
                )
            }
            composable(
                route = Routes.HISTORY,
                arguments = listOf(navArgument("memberId") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = ""
                })
            ) {
                LocationHistoryScreen(
                    onBack = { navController.popBackStack() },
                    onOpenMap = { id -> navController.navigate("map?memberId=$id") }
                )
            }
            composable(Routes.PLACES) {
                PlacesScreen(
                    onOpenPlaceOnMap = { lat, lon ->
                        navController.navigate("map?lat=$lat&lon=$lon")
                    }
                )
            }
            composable(Routes.CIRCLES) {
                CirclesScreen(
                    onOpenPlaces = { navigateToTopLevelTab(navController, Routes.PLACES) },
                    onBack = { navController.popBackStack() }
                )
            }
            composable(Routes.NOTIFICATIONS) {
                NotificationsScreen(onBack = { navController.popBackStack() })
            }
            composable(Routes.SETTINGS) {
                SettingsScreen(
                    onOpenLife360Login = { navController.navigate(Routes.LOGIN_WEB) }
                )
            }
            composable(Routes.LOGIN_WEB) {
                val loginVm: LoginViewModel = hiltViewModel()
                val state by loginVm.uiState.collectAsStateWithLifecycle()
                LaunchedEffect(state.done) {
                    if (state.done) {
                        loginVm.resetDone()
                        navController.popBackStack(Routes.DASHBOARD, inclusive = false)
                    }
                }
                Box(modifier = Modifier.fillMaxSize()) {
                    Life360WebLoginScreen(
                        onTokenCaptured = { token, source ->
                            loginVm.onTokenCaptured(token, source)
                        },
                        onCancel = { navController.popBackStack() },
                        onUnsupported = {
                            Toast.makeText(
                                context,
                                "This device's WebView is too old — please use manual token",
                                Toast.LENGTH_LONG
                            ).show()
                            navController.popBackStack()
                        }
                    )
                    if (state.isWorking) {
                        LoadingCirclesOverlay()
                    }
                    state.error?.let { err ->
                        AlertDialog(
                            onDismissRequest = { loginVm.clearError() },
                            title = { Text("Sign-in issue") },
                            text = { Text(err) },
                            confirmButton = {
                                TextButton(onClick = {
                                    loginVm.clearError()
                                    navController.popBackStack()
                                }) { Text("Back") }
                            }
                        )
                    }
                }
            }
        }
    }
}
