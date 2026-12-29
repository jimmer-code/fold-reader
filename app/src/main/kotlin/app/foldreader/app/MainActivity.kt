package app.foldreader.app

import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import app.foldreader.engine.ReaderController
import app.foldreader.engine.ReaderTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val repository by lazy { BookRepository(applicationContext) }
    private var activeReaderController: ReaderController? = null
    private var volumeKeyPageTurnEnabled by mutableStateOf(true)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        WindowCompat.setDecorFitsSystemWindows(window, false)
        lifecycleScope.launch {
            repository.preferences.preferences.collect { volumeKeyPageTurnEnabled = it.volumeKeyPageTurn }
        }
        setContent {
            val preferences by repository.preferences.preferences.collectAsStateWithLifecycle(ReaderPreferences())
            FoldReaderTheme(theme = preferences.typography.theme) {
                Surface {
                    FoldReaderApp(
                        repository = repository,
                        onReaderControllerChanged = { activeReaderController = it },
                    )
                }
            }
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (volumeKeyPageTurnEnabled && event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_VOLUME_UP -> {
                    activeReaderController?.prevPage()
                    return activeReaderController != null
                }
                KeyEvent.KEYCODE_VOLUME_DOWN -> {
                    activeReaderController?.nextPage()
                    return activeReaderController != null
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }
}

@Composable
private fun FoldReaderApp(
    repository: BookRepository,
    onReaderControllerChanged: (ReaderController?) -> Unit,
) {
    val navController = rememberNavController()
    val activity = LocalContext.current as? android.app.Activity
    if (activity == null) return
    NavHost(navController = navController, startDestination = "bookshelf") {
        composable("bookshelf") {
            val layout = rememberFoldLayoutState(activity)
            BookshelfScreen(
                repository = repository,
                layout = layout,
                onOpenBook = { book, bilingual ->
                    navController.navigate("reader/${book.id}?openBilingual=$bilingual")
                },
            )
        }
        composable(
            route = "reader/{bookId}?openBilingual={openBilingual}",
            arguments = listOf(
                navArgument("bookId") { type = NavType.StringType },
                navArgument("openBilingual") {
                    type = NavType.BoolType
                    defaultValue = false
                },
            ),
        ) { entry ->
            val bookId = entry.arguments?.getString("bookId") ?: return@composable
            ReaderScreen(
                activity = activity,
                repository = repository,
                bookId = bookId,
                openBilingual = entry.arguments?.getBoolean("openBilingual") ?: false,
                onBack = { navController.popBackStack() },
                onControllerReady = onReaderControllerChanged,
            )
        }
    }
}

@Composable
private fun FoldReaderTheme(theme: ReaderTheme, content: @Composable () -> Unit) {
    val dark = theme.isDark || (theme == ReaderTheme.PAPER && isSystemInDarkTheme())
    val background = Color(android.graphics.Color.parseColor(theme.backgroundHex))
    val surface = Color(android.graphics.Color.parseColor(theme.surfaceHex))
    val text = Color(android.graphics.Color.parseColor(theme.textHex))
    val muted = Color(android.graphics.Color.parseColor(theme.mutedTextHex))
    val border = Color(android.graphics.Color.parseColor(theme.borderHex))
    val accent = Color(android.graphics.Color.parseColor(theme.accentHex))
    val scheme = if (dark) {
        darkColorScheme(
            primary = accent,
            onPrimary = background,
            background = background,
            onBackground = text,
            surface = surface,
            onSurface = text,
            surfaceVariant = surface,
            onSurfaceVariant = muted,
            outline = border,
            outlineVariant = border,
            secondaryContainer = border,
            onSecondaryContainer = text,
            primaryContainer = border,
            onPrimaryContainer = text,
        )
    } else {
        lightColorScheme(
            primary = accent,
            onPrimary = Color.White,
            background = background,
            onBackground = text,
            surface = surface,
            onSurface = text,
            surfaceVariant = surface,
            onSurfaceVariant = muted,
            outline = border,
            outlineVariant = border,
            secondaryContainer = border,
            onSecondaryContainer = text,
            primaryContainer = border,
            onPrimaryContainer = text,
        )
    }
    MaterialTheme(colorScheme = scheme, content = content)
}
