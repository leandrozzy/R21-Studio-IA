package br.r21.studio

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material.icons.filled.ViewList
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import br.r21.studio.data.JobStatus
import br.r21.studio.domain.NBox
import br.r21.studio.tracking.VideoProbe
import br.r21.studio.ui.AthletesScreen
import br.r21.studio.ui.HomeScreen
import br.r21.studio.ui.JobDetailScreen
import br.r21.studio.ui.LibraryScreen
import br.r21.studio.ui.ProjectsScreen
import br.r21.studio.ui.R21Theme
import br.r21.studio.ui.SelectPlayerScreen
import br.r21.studio.ui.SettingsScreen
import br.r21.studio.ui.StudioScreen
import br.r21.studio.ui.StudioViewModel
import br.r21.studio.work.Queue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private val vm: StudioViewModel by viewModels()
    private val autoVm: br.r21.studio.ui.AutoViewModel by viewModels()
    private var pendingNav by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleIntent(intent)
        setContent {
            val s by R21App.instance.prefs.settings.collectAsState(initial = br.r21.studio.data.Settings())
            R21Theme(s.theme) { Surface(Modifier.fillMaxSize()) { Root(vm, autoVm, pendingNav) { pendingNav = false } } }
        }
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); handleIntent(intent) }

    @Suppress("DEPRECATION")
    private fun handleIntent(i: Intent?) {
        if (i == null) return
        val uris = ArrayList<Uri>()
        when (i.action) {
            Intent.ACTION_SEND -> (if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java) else i.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))?.let { uris.add(it) }
            Intent.ACTION_SEND_MULTIPLE -> (if (Build.VERSION.SDK_INT >= 33) i.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java) else i.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM))?.let { uris.addAll(it) }
        }
        if (uris.isNotEmpty()) { vm.addUris(uris, persist = false); pendingNav = true }
    }
}

private data class Tab(val route: String, val label: String, val icon: ImageVector)

@Composable
private fun Root(vm: StudioViewModel, autoVm: br.r21.studio.ui.AutoViewModel, goStudio: Boolean, consumed: () -> Unit) {
    val nav = rememberNavController()
    val tabs = listOf(Tab("home", "Início", Icons.Default.Home), Tab("projects", "Projetos", Icons.Default.ViewList), Tab("studio", "Estúdio", Icons.Default.Movie),
        Tab("library", "Biblioteca", Icons.Default.VideoLibrary), Tab("settings", "Ajustes", Icons.Default.Settings))
    val entry by nav.currentBackStackEntryAsState()
    val route = entry?.destination?.route ?: "home"
    LaunchedEffect(goStudio) { if (goStudio) { nav.navigate("studio") { launchSingleTop = true }; consumed() } }
    val showBar = route in tabs.map { it.route }
    Scaffold(bottomBar = {
        if (showBar) NavigationBar {
            tabs.forEach { t -> NavigationBarItem(selected = route == t.route, onClick = { nav.navigate(t.route) { popUpTo("home"); launchSingleTop = true } }, icon = { Icon(t.icon, t.label) }, label = { Text(t.label) }) }
        }
    }) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            NavHost(nav, startDestination = "home") {
                composable("home") { HomeScreen(vm, onNew = { nav.navigate("studio") }, onBatch = { nav.navigate("studio") }, onProjects = { nav.navigate("projects") }, onOpen = { nav.navigate("job/$it") }, onAuto = { nav.navigate("auto") }) }
                composable("auto") { br.r21.studio.ui.AutoHomeScreen(onNew = { nav.navigate("auto/new") }, onSetup = { nav.navigate("auto/setup/$it") }, onOpen = { nav.navigate("auto/project/$it") }, onBack = { nav.popBackStack() }) }
                composable("auto/new") { br.r21.studio.ui.AutoNewProjectScreen(autoVm, onCreated = { id -> nav.navigate("auto/project/$id") { popUpTo("auto") } }, onSetup = { nav.navigate("auto/setup/$it") }, onBack = { nav.popBackStack() }) }
                composable("auto/setup/{tab}", listOf(navArgument("tab") { type = NavType.IntType })) { be -> br.r21.studio.ui.AutoSetupScreen(be.arguments?.getInt("tab") ?: 0, onAddRef = { nav.navigate("auto/ref") }, onBack = { nav.popBackStack() }) }
                composable("auto/ref") { br.r21.studio.ui.AutoReferenceScreen { nav.popBackStack() } }
                composable("auto/project/{id}", listOf(navArgument("id") { type = NavType.LongType })) { be -> br.r21.studio.ui.AutoProjectScreen(be.arguments?.getLong("id") ?: 0L, onBack = { nav.popBackStack() }, onHome = { nav.navigate("auto") }, onSeed = { nav.navigate("auto/seed/$it") }) }
                composable("auto/seed/{vid}", listOf(navArgument("vid") { type = NavType.LongType })) { be -> AutoSeedRoute(be.arguments?.getLong("vid") ?: 0L, nav) }
                composable("studio") { StudioScreen(vm, onSelect = { nav.navigate("select/$it") }, onGenerated = { nav.navigate("projects") { popUpTo("home") } }, onAthletes = { nav.navigate("athletes") }) }
                composable("projects") { ProjectsScreen(onOpen = { nav.navigate("job/$it") }, onReselect = { nav.navigate("reselect/$it") }, onOpenAuto = { nav.navigate("auto/project/$it") }) }
                composable("library") { LibraryScreen(vm) { nav.navigate("studio") } }
                composable("settings") { SettingsScreen() }
                composable("athletes") { AthletesScreen { nav.popBackStack() } }
                composable("select/{idx}", listOf(navArgument("idx") { type = NavType.IntType })) { be ->
                    val idx = be.arguments?.getInt("idx") ?: 0
                    val item = vm.items.getOrNull(idx)
                    if (item?.info == null) { LaunchedEffect(Unit) { nav.popBackStack() } } else {
                        SelectPlayerScreen(item.uri, item.info, item.selTimeUs, item.box, "Selecionar jogador — ${item.name}", item.events, item.seeds,
                            onConfirm = { t, b, ev, sd ->
                                vm.setSelection(idx, t, b, ev, sd)
                                // em lote: segue direto para o próximo vídeo sem seleção
                                val next = vm.items.indexOfFirst { it.box == null && it.info != null }
                                if (next >= 0) nav.navigate("select/$next") { popUpTo("studio") } else nav.popBackStack()
                            }, onBack = { nav.popBackStack() })
                    }
                }
                composable("reselect/{id}", listOf(navArgument("id") { type = NavType.LongType })) { be ->
                    ReselectRoute(be.arguments?.getLong("id") ?: 0L, nav)
                }
                composable("job/{id}", listOf(navArgument("id") { type = NavType.LongType })) { be -> JobDetailScreen(be.arguments?.getLong("id") ?: 0L) { nav.popBackStack() } }
            }
        }
    }
}

@Composable
private fun ReselectRoute(id: Long, nav: NavHostController) {
    val app = R21App.instance; val ctx = androidx.compose.ui.platform.LocalContext.current; val scope = rememberCoroutineScope()
    var data by remember { mutableStateOf<Pair<br.r21.studio.data.JobEntity, br.r21.studio.domain.VideoInfo>?>(null) }
    LaunchedEffect(id) {
        data = withContext(Dispatchers.IO) { app.dao.job(id)?.let { j -> VideoProbe.probe(ctx, Uri.parse(j.sourceUri))?.let { j to it } } }
        if (data == null) nav.popBackStack()
    }
    val d = data ?: return
    val (j, info) = d
    SelectPlayerScreen(Uri.parse(j.sourceUri), info, if (j.selTimeUs >= 0) j.selTimeUs else 0, if (j.selTimeUs >= 0) NBox(j.selL, j.selT, j.selR, j.selB) else null, "Corrigir seleção — ${j.displayName}",
        br.r21.studio.domain.JobConfig.fromJson(j.configJson).events, br.r21.studio.domain.JobConfig.fromJson(j.configJson).extraSeeds,
        onConfirm = { t, b, ev, sd ->
            scope.launch(Dispatchers.IO) {
                app.dao.updateJob(j.copy(configJson = br.r21.studio.domain.JobConfig.fromJson(j.configJson).copy(events = ev, extraSeeds = sd).toJson(), selTimeUs = t, selL = b.l, selT = b.t, selR = b.r, selB = b.b, status = JobStatus.PRONTO, progress = 0f, message = "", stage = "", coverage = -1f, trackKey = ""))
                Queue.enqueue(ctx, j.id)
            }
            nav.popBackStack()
        }, onBack = { nav.popBackStack() })
}

@Composable
private fun AutoSeedRoute(videoId: Long, nav: NavHostController) {
    val app = R21App.instance; val ctx = androidx.compose.ui.platform.LocalContext.current; val scope = rememberCoroutineScope()
    var data by remember { mutableStateOf<Triple<br.r21.studio.data.AutoVideoEntity, br.r21.studio.domain.VideoInfo, List<br.r21.studio.domain.SeedMark>>?>(null) }
    LaunchedEffect(videoId) {
        data = withContext(Dispatchers.IO) { app.dao.autoVideo(videoId)?.let { v -> VideoProbe.probe(ctx, Uri.parse(v.uri))?.let { Triple(v, it, br.r21.studio.auto.AutoSeeds.load(ctx, videoId)) } } }
        if (data == null) nav.popBackStack()
    }
    val d = data ?: return
    val (v, info, seeds) = d
    val first = seeds.firstOrNull()
    SelectPlayerScreen(Uri.parse(v.uri), info, first?.tUs ?: 0, first?.box, "Marcar atleta — ${v.name}", emptyList(), seeds,
        onConfirm = { t, b, _, extra ->
            scope.launch(Dispatchers.IO) {
                val all = extra + br.r21.studio.domain.SeedMark(t, b.l, b.t, b.r, b.b)
                br.r21.studio.auto.AutoSeeds.save(ctx, videoId, all)
                // também aprende a aparência do uniforme como referência (para a busca automática em outros vídeos)
                try { if (app.dao.refsOnce().size < 8) br.r21.studio.auto.VideoAnalyzer.appearanceAt(ctx, Uri.parse(v.uri), t, b)?.let { a ->
                    app.dao.insertRef(br.r21.studio.data.AthleteRefEntity(label = "Marcada em ${v.name}", torso = br.r21.studio.auto.VideoAnalyzer.floatsToBytes(a.torso), legs = br.r21.studio.auto.VideoAnalyzer.floatsToBytes(a.legs))) } } catch (_: Exception) {}
            }
            nav.popBackStack()
        }, onBack = { nav.popBackStack() })
}
