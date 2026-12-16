package com.dearbaoba.phonestorageanalyzer.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Person
import androidx.compose.ui.res.painterResource
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.dearbaoba.phonestorageanalyzer.AppViewModel

private data class Tab(val route: String, val label: String)

@Composable
fun AppRoot(vm: AppViewModel) {
    val state by vm.ui.collectAsStateWithLifecycle()
    val nav = rememberNavController()
    val snack = remember { SnackbarHostState() }
    val back by nav.currentBackStackEntryAsState()
    val route = back?.destination?.route ?: if (state.onboardingDone) "overview" else "onboarding"
    val head = route.substringBefore("?").substringBefore("/")
    val showBar = head in setOf("overview", "apps", "perms", "files", "nas", "me")
    var seenToken by remember { mutableIntStateOf(0) }
    val sender = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        vm.onSystemWriteResult(result.resultCode == android.app.Activity.RESULT_OK)
    }
    LaunchedEffect(state.pendingSenderToken) {
        if (state.pendingSenderToken == 0 || state.pendingSenderToken == seenToken) return@LaunchedEffect
        seenToken = state.pendingSenderToken
        val pending = vm.takePending() ?: return@LaunchedEffect
        try {
            sender.launch(IntentSenderRequest.Builder(pending.intentSender).build())
        } catch (_: Throwable) {
            vm.onSystemWriteResult(false)
        }
    }
    LaunchedEffect(state.message) {
        val message = state.message ?: return@LaunchedEffect
        snack.showSnackbar(message)
        vm.consumeMessage()
    }
    LaunchedEffect(state.onboardingDone) {
        if (!state.onboardingDone) return@LaunchedEffect
        if (vm.scanOnOpen()) {
            nav.navigate("scan") { launchSingleTop = true }
        }
    }
    val lifecycle = LocalLifecycleOwner.current
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            vm.refreshAccess()
        }
    }
    val tabs = listOf(
        Tab("overview", "总览"),
        Tab("apps", "应用"),
        Tab("perms", "权限"),
        Tab("files", "文件"),
        Tab("nas", "NAS"),
        Tab("me", "我的"),
    )
    fun scan() {
        vm.startScan()
        nav.navigate("scan") { launchSingleTop = true }
    }
    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { SnackbarHost(snack) },
        bottomBar = {
            if (showBar) {
                NavigationBar {
                    tabs.forEach { tab ->
                        NavigationBarItem(
                            selected = head == tab.route,
                            onClick = {
                                nav.navigate(tab.route) {
                                    popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            },
                            icon = {
                                if (tab.route == "nas") {
                                    Icon(painterResource(com.dearbaoba.phonestorageanalyzer.R.drawable.ic_nas), contentDescription = tab.label)
                                } else {
                                    Icon(
                                        when (tab.route) {
                                            "overview" -> Icons.Outlined.Home
                                            "apps" -> Icons.Outlined.Search
                                            "perms" -> Icons.Outlined.Lock
                                            "files" -> Icons.Outlined.Info
                                            else -> Icons.Outlined.Person
                                        },
                                        contentDescription = tab.label,
                                    )
                                }
                            },
                            label = { Text(tab.label) },
                        )
                    }
                }
            }
        },
    ) { padding ->
        NavHost(
            navController = nav,
            startDestination = if (state.onboardingDone) "overview" else "onboarding",
            modifier = Modifier.padding(padding),
        ) {
            composable("onboarding") {
                OnboardingScreen(onSkip = { nav.navigate("overview") { popUpTo("onboarding") { inclusive = true } } }, onScan = {
                    vm.startScan()
                    nav.navigate("scan") { popUpTo("onboarding") { inclusive = true } }
                }, vm = vm)
            }
            composable("overview") {
                OverviewScreen(state, onScan = { scan() }, onOpenCategory = { id ->
                    val bucket = when (id) {
                        "apps" -> null
                        "images" -> "image"
                        "videos" -> "video"
                        "audio" -> "audio"
                        "docs" -> "document"
                        "downs" -> "download"
                        "other" -> "document"
                        "dirs" -> "dir"
                        else -> "advice"
                    }
                    if (id == "apps" || id == "idle") {
                        nav.navigate(if (id == "idle") "apps?board=idle" else "apps")
                    } else nav.navigate("files?bucket=$bucket")
                })
            }
            composable(
                "apps?board={board}",
                arguments = listOf(navArgument("board") { type = NavType.StringType; defaultValue = "apps" }),
            ) { entry ->
                AppsScreen(state, entry.arguments?.getString("board"), { pkg -> nav.navigate("detail/${Uri.encode(pkg)}") }) {
                    vm.trimSystemCache()
                }
            }
            composable(
                "files?bucket={bucket}",
                arguments = listOf(navArgument("bucket") { type = NavType.StringType; defaultValue = "advice" }),
            ) { entry ->
                FilesScreen(state, vm, entry.arguments?.getString("bucket"))
            }
            composable("files") { FilesScreen(state, vm, "advice") }
            composable("nas") { NasScreen(vm) }
            composable("perms") {
                PermsScreen(state, vm) { pkg -> nav.navigate("detail/${Uri.encode(pkg)}") }
            }
            composable("me") { MeScreen(state, vm) { scan() } }
            composable("scan") {
                ScanScreen(
                    state = state,
                    onCancel = { vm.cancelScan() },
                    onDone = {
                        nav.navigate("overview") {
                            popUpTo(nav.graph.id) { inclusive = true }
                            launchSingleTop = true
                        }
                    },
                    onStart = { vm.startScan() },
                )
            }
            composable(
                "detail/{pkg}",
                arguments = listOf(navArgument("pkg") { type = NavType.StringType }),
            ) { entry ->
                val pkg = Uri.decode(entry.arguments?.getString("pkg").orEmpty())
                DetailScreen(state.apps.find { it.packageName == pkg }, state, vm) { nav.popBackStack() }
            }
        }
    }
}
