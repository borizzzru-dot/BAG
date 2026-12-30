@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
package app.bag.messenger.ui.chat

import app.bag.messenger.i18n.tr

import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.SystemClock
import android.widget.ImageView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Gif
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.bag.messenger.ui.common.LocalRepo
import app.bag.messenger.net.ConnState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.util.Locale

private val klipyMediaSlots = Semaphore(3)
private val PRIVACY get() = tr("KLIPY получает ваш IP-адрес, отправленные запросы поиска, язык, случайный ID устройства и события выбора GIF. BAG не передаёт контакты, ID аккаунта, имена собеседников или переписку. После разрешения видимые GIF в чате будут автоматически загружаться напрямую с KLIPY. Медиа не сохраняются на диске устройства или сервере BAG. Разрешение можно отключить на вкладке GIF.")
private fun localeCode(): String = app.bag.messenger.i18n.BagLanguage.locale.let { l ->
    val language = l.language.takeIf { it.length == 2 } ?: "ru"
    val country = l.country.takeIf { it.length == 2 } ?: "RU"
    language.lowercase(Locale.ROOT) + "_" + country.uppercase(Locale.ROOT)
}
private fun providerError(e: Throwable): String = if (e is KlipyLimited)
    tr("KLIPY ограничил число запросов. Повторите позже.")
else tr("KLIPY временно недоступен. Проверьте доступ и соединение.")

/** The online pane is the first GIF-tab content; local GIFs remain a separate section. */
@Composable
internal fun KlipyGifPanel(
    modifier: Modifier = Modifier, onSend: (KlipyReference) -> Unit,
    onResultsChanged: (Boolean) -> Unit = {},
) {
    val context = LocalContext.current
    val repo = LocalRepo.current
    val state by repo.state.collectAsStateWithLifecycle()
    val connection by repo.connection.collectAsStateWithLifecycle()
    val account = state.profile?.token
    val (consentStore, consent) = rememberKlipyConsent(state.profile?.id.orEmpty())
    val store = remember { KlipyKeyStore(context) }
    val api = remember { KlipyFixture.client(context) ?: KlipyClient() }
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    var key by remember(account) { mutableStateOf(KlipyFixture.key(context) ?: store.read()) }
    var managed by remember(account) { mutableStateOf(false) }
    var checking by remember(account) { mutableStateOf(false) }
    var keyInput by remember(account) { mutableStateOf("") }
    var query by remember(account) { mutableStateOf("") }
    var activeQuery by remember(account) { mutableStateOf("") }
    var categories by remember(account) { mutableStateOf<List<KlipyCategory>>(emptyList()) }
    var results by remember(account) { mutableStateOf<List<KlipyResult>>(emptyList()) }
    var categoriesLoading by remember { mutableStateOf(false) }
    var inResults by remember { mutableStateOf(false) }
    var page by remember { mutableIntStateOf(0) }
    var next by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var sending by remember { mutableStateOf(false) }
    var changingConsent by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var reportItem by remember { mutableStateOf<KlipyResult?>(null) }
    var lastRequest by remember { mutableLongStateOf(-10_000L) }
    var requestJob by remember { mutableStateOf<Job?>(null) }
    var requestSerial by remember { mutableIntStateOf(0) }
    var sendJob by remember { mutableStateOf<Job?>(null) }
    fun authorized(): Boolean = consentStore.allowed() && repo.state.value.profile?.token == account

    // Recheck managed access each opening, never persist a managed key.
    LaunchedEffect(account, state.accountServer, connection) {
        if (repo.supportsManagedKlipy && connection == ConnState.ONLINE && key == null) {
            checking = true
            try {
                val issued = repo.managedKlipyKey()
                if (issued != null && repo.state.value.profile?.token == account) { key = issued; managed = true }
            } finally { checking = false }
        } else if (managed && connection != ConnState.ONLINE) {
            key = null; managed = false
        }
    }
    LaunchedEffect(account, key, consent) {
        requestSerial++
        requestJob?.cancel(); requestJob = null
        sendJob?.cancel(); sendJob = null
        categories = emptyList(); results = emptyList(); inResults = false
        loading = false; sending = false; page = 0; next = false; error = null
        val auth = key
        if (auth != null && consent && authorized()) {
            categoriesLoading = true
            try {
                val response = api.categories(auth, localeCode())
                if (authorized()) categories = response
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = providerError(e) }
            finally { categoriesLoading = false }
        } else categoriesLoading = false
    }

    fun resetToCategories() {
        requestSerial++
        requestJob?.cancel(); requestJob = null; loading = false
        inResults = false; results = emptyList(); page = 0; next = false; query = ""; error = null
        keyboard?.hide()
    }
    // This is inside the sheet's dialog composition: consume the inner
    // navigation before the dialog or the activity can close. The parent also
    // disables Material3's own back-to-dismiss while this destination is open.
    val nestedBack = inResults && consent && key != null
    val resultsChanged by rememberUpdatedState(onResultsChanged)
    SideEffect { resultsChanged(nestedBack) }
    DisposableEffect(Unit) { onDispose { resultsChanged(false) } }
    BackHandler(enabled = nestedBack && reportItem == null) {
        if (!sending) resetToCategories()
    }
    fun load(q: String, p: Int) {
        val auth = key ?: return
        if (!authorized() || loading || sending || p !in 1..10) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastRequest < 1000L) { error = tr("Подождите секунду перед следующим запросом."); return }
        lastRequest = now; loading = true; error = null; inResults = true
        if (p == 1) { results = emptyList(); page = 0; next = false; activeQuery = q }
        keyboard?.hide()
        val ticket = ++requestSerial
        requestJob = scope.launch {
            try {
                val id = withContext(Dispatchers.IO) { store.customer() }
                if (!authorized()) return@launch
                val result = api.results(auth, id, q, p, localeCode())
                if (authorized() && ticket == requestSerial) {
                    results = if (p == 1) result.items else results + result.items
                    page = p; next = result.next && p < 10
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { if (ticket == requestSerial) error = providerError(e) }
            finally { if (ticket == requestSerial) loading = false }
        }
    }
    fun send(item: KlipyResult) {
        val auth = key ?: return
        val ref = item.reference() ?: return
        if (!authorized() || sending || loading) return
        sending = true; error = null
        val submittedQuery = activeQuery
        sendJob = scope.launch {
            try {
                val id = withContext(Dispatchers.IO) { store.customer() }
                if (!authorized()) return@launch
                if (api.share(auth, id, item.slug, submittedQuery)) {
                    if (authorized()) onSend(ref)
                } else error = tr("Не удалось отправить GIF. Повторите позже.")
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = providerError(e) }
            finally { sending = false }
        }
    }
    fun changeConsent(value: Boolean) {
        if (changingConsent) return
        changingConsent = true
        scope.launch {
            val ok = withContext(Dispatchers.IO) { consentStore.setAllowed(value) }
            changingConsent = false
            if (!ok) error = tr("Не удалось сохранить разрешение.")
        }
    }

    Column(modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        OutlinedTextField(
            query, { query = it.take(120) }, modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Search KLIPY" },
            placeholder = { Text("Search KLIPY") }, singleLine = true,
            enabled = key != null && consent && !sending,
            shape = RoundedCornerShape(24.dp),
            trailingIcon = { IconButton({ load(query.trim(), 1) }, enabled = key != null && consent && !loading && !sending) {
                Icon(Icons.Default.Search, tr("Найти GIF"))
            } },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { load(query.trim(), 1) }),
        )
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Powered by KLIPY · BAG", Modifier.weight(1f), style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (consent) TextButton({ changeConsent(false) }, enabled = !changingConsent && !sending) { Text(tr("Отключить")) }
        }
        when {
            checking && key == null -> {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(tr("Проверяем доступ KLIPY…"))
                Spacer(Modifier.weight(1f))
            }
            key == null -> Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(tr("Каталог KLIPY не подключён"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(tr("Если владелец BAG разрешил доступ, ключ будет получен автоматически. Можно ввести собственный ключ."))
                OutlinedTextField(keyInput, { keyInput = it.take(200) }, Modifier.fillMaxWidth(),
                    label = { Text(tr("Ключ API KLIPY")) }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
                Button(onClick = {
                    val value = keyInput.trim()
                    if (loading) return@Button
                    loading = true
                    scope.launch {
                        val ok = withContext(Dispatchers.IO) { store.save(value) }
                        keyInput = ""
                        if (ok) { key = value; error = null } else error = tr("Не удалось безопасно сохранить ключ.")
                        loading = false
                    }
                }, enabled = !loading && KlipyProtocol.key(keyInput.trim())) { Text(tr("Сохранить ключ на устройстве")) }
                Text(tr("Ключ защищён Android Keystore и не входит в APK."), style = MaterialTheme.typography.bodySmall)
            }
            !consent -> Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                // Keep explicit permission visible without rolling the disclosure
                // off the bottom of a compact media sheet; the entire text can scroll.
                Text(tr("Перед подключением к KLIPY"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                    Text(PRIVACY, style = MaterialTheme.typography.bodyMedium)
                    if (!managed) TextButton({
                        if (!loading) scope.launch {
                            loading = true
                            if (withContext(Dispatchers.IO) { store.clear() }) { key = null; keyInput = ""; error = null }
                            else error = tr("Не удалось удалить ключ.")
                            loading = false
                        }
                    }, enabled = !loading) { Text(tr("Удалить ключ и анонимный ID")) }
                }
                Button({ changeConsent(true) }, enabled = !changingConsent, modifier = Modifier.fillMaxWidth()) { Text(tr("Разрешить GIF KLIPY")) }
            }
            inResults -> {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(::resetToCategories, enabled = !sending) { Text(tr("‹ Категории")) }
                    Spacer(Modifier.weight(1f))
                    if (sending) CircularProgressIndicator(Modifier.size(24.dp))
                }
                if (loading && results.isEmpty()) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (!loading && page > 0 && results.isEmpty()) Text(tr("Нет результатов."))
                LazyVerticalStaggeredGrid(
                    columns = StaggeredGridCells.Fixed(2), modifier = Modifier.fillMaxWidth().weight(1f),
                    verticalItemSpacing = 6.dp, horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(results.size, key = { it }) { index ->
                        val item = results[index]
                        KlipyResultTile(api, item, enabled = !sending && !loading, canLoad = ::authorized,
                            onSend = { send(item) }, onReport = { reportItem = item })
                    }
                    if (next) item(span = StaggeredGridItemSpan.FullLine) {
                        OutlinedButton({ load(activeQuery, page + 1) }, enabled = !loading && !sending, modifier = Modifier.fillMaxWidth()) {
                            Text(if (loading) tr("Загрузка…") else tr("Ещё GIF"))
                        }
                    }
                }
            }
            else -> {
                if (categoriesLoading) LinearProgressIndicator(Modifier.fillMaxWidth())
                val entries = listOf(KlipyProtocol.trendingCategory()) + categories
                LazyVerticalStaggeredGrid(
                    columns = StaggeredGridCells.Fixed(2), modifier = Modifier.fillMaxWidth().weight(1f),
                    verticalItemSpacing = 7.dp, horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    items(entries.size, key = { it }) { i ->
                        val category = entries[i]
                        KlipyCategoryTile(api, category, ::authorized) {
                            query = category.query
                            load(category.query, 1)
                        }
                    }
                }
            }
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, maxLines = 3) }
    }
    reportItem?.let { item ->
        KlipyReportDialog(store, api, item.slug, onDismiss = { reportItem = null }, onResult = { error = it }, keyForReport = { key })
    }
}

@Composable
private fun KlipyCategoryTile(api: KlipyClient, category: KlipyCategory, canLoad: () -> Boolean, onClick: () -> Unit) {
    Box(Modifier.fillMaxWidth().aspectRatio(1.55f).clip(RoundedCornerShape(13.dp))
        .background(MaterialTheme.colorScheme.surfaceContainerHigh).clickable(onClick = onClick)
        .semantics { contentDescription = category.title }, contentAlignment = Alignment.Center) {
        val url = category.previewUrl
        val format = category.format
        if (url != null && format != null) KlipyImage(api, url, format, Modifier.fillMaxSize(), canLoad,
            category = true, crop = true, thumbnailOnly = true)
        else KlipyCategoryPlaceholder()
        Box(Modifier.fillMaxWidth().align(Alignment.BottomCenter).background(Color.Black.copy(alpha = .60f)).padding(6.dp)) {
            Text(category.title, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
        }
    }
}

/** A missing category cover does not mean its GIF collection is unavailable. */
@Composable
private fun KlipyCategoryPlaceholder() {
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.secondaryContainer).padding(bottom = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Icon(Icons.Default.Gif, contentDescription = null, modifier = Modifier.size(32.dp),
            tint = MaterialTheme.colorScheme.onSecondaryContainer)
        Text(tr("Открыть подборку"), style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSecondaryContainer, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun KlipyResultTile(api: KlipyClient, item: KlipyResult, enabled: Boolean, canLoad: () -> Boolean, onSend: () -> Unit, onReport: () -> Unit) {
    var ready by remember(item.thumbnailUrl) { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth().aspectRatio(item.aspect).clip(RoundedCornerShape(12.dp))
        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
        .semantics { contentDescription = if (ready) item.title else tr("Загрузка · ") + item.title }
        .combinedClickable(enabled = enabled, role = Role.Button,
            onClick = { if (ready && item.reference() != null) onSend() }, onLongClick = onReport)) {
        val url = item.thumbnailUrl
        if (url != null) KlipyImage(api, url, item.thumbnailFormat, Modifier.fillMaxSize(), canLoad,
            thumbnailOnly = true, onLoaded = { ready = it })
        else Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text(tr("GIF недоступен"), style = MaterialTheme.typography.labelSmall) }
        KlipyCredit(item.credit, Modifier.align(Alignment.BottomStart))
    }
}

/** Creator/source credit supplied by KLIPY is required by its API terms.
 * Keep it unobtrusive, but readily visible to the viewer. */
@Composable
private fun KlipyCredit(credit: String, modifier: Modifier = Modifier) {
    if (credit.isNotBlank()) Text(credit, modifier.background(Color.Black.copy(alpha = .66f), RoundedCornerShape(topEnd = 5.dp))
        .padding(horizontal = 5.dp, vertical = 2.dp), color = Color.White,
        style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/** The normal chat bubble supplies message time/status. A consented GIF is
 * animated inline without title, URL, size, or provider text card. */
@Composable
internal fun KlipyChatCard(ref: KlipyReference, enabled: Boolean = true) {
    val repo = LocalRepo.current
    val state by repo.state.collectAsStateWithLifecycle()
    val (consentStore, consent) = rememberKlipyConsent(state.profile?.id.orEmpty())
    val context = LocalContext.current
    val client = remember { KlipyFixture.client(context) ?: KlipyClient() }
    val scope = rememberCoroutineScope()
    var ask by remember(ref.mediaUrl) { mutableStateOf(false) }
    var changing by remember { mutableStateOf(false) }
    var consentError by remember { mutableStateOf(false) }
    var aspect by remember(ref.mediaUrl) { mutableFloatStateOf(1f) }
    Column(Modifier.widthIn(max = 260.dp)) {
        if (consent) {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val width = minOf(maxWidth, 260.dp, 320.dp * aspect)
                Box(Modifier.width(width).height(width / aspect).clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerLow)) {
                    KlipyImage(client, ref.mediaUrl, "gif", Modifier.fillMaxSize(), { consentStore.allowed() },
                        onAspect = { aspect = it }, thumbnailOnly = false)
                    KlipyCredit(ref.credit, Modifier.align(Alignment.BottomStart))
                }
            }
        } else {
            Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.width(200.dp)) {
                Column(Modifier.padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("GIF", style = MaterialTheme.typography.titleMedium)
                    TextButton({ ask = true }, enabled = enabled && !changing) { Text(tr("Показать GIF")) }
                }
            }
        }
    }
    if (ask) AlertDialog(
        onDismissRequest = { ask = false }, title = { Text(tr("Разрешить GIF KLIPY?")) },
        text = { Column { Text(PRIVACY); if (consentError) Text(tr("Не удалось сохранить разрешение."), color = MaterialTheme.colorScheme.error) } },
        confirmButton = { TextButton({
            if (!changing) {
                changing = true
                scope.launch {
                    val ok = withContext(Dispatchers.IO) { consentStore.setAllowed(true) }
                    changing = false; consentError = !ok
                    if (ok) ask = false
                }
            }
        }, enabled = !changing) { Text(tr("Разрешить")) } },
        dismissButton = { TextButton({ ask = false }) { Text(tr("Отмена")) } },
    )
}

/** Report remains an explicit context-menu action, not extra chat text. */
@Composable
internal fun KlipyReportReference(ref: KlipyReference, onDismiss: () -> Unit, onResult: (String) -> Unit) {
    val ctx = LocalContext.current
    val repo = LocalRepo.current
    val store = remember { KlipyKeyStore(ctx) }
    val api = remember { KlipyFixture.client(ctx) ?: KlipyClient() }
    KlipyReportDialog(store, api, ref.slug, onDismiss, onResult,
        keyForReport = { KlipyFixture.key(ctx) ?: withContext(Dispatchers.IO) { store.read() } ?: repo.managedKlipyKey() })
}

@Composable
private fun KlipyReportDialog(store:KlipyKeyStore,api:KlipyClient,slug:String,onDismiss:()->Unit,onResult:(String)->Unit,keyForReport:suspend ()->String?) {
    val scope=rememberCoroutineScope()
    val choices=listOf(tr("Непристойный контент"),tr("Насилие"),tr("Ненависть"),tr("Преследование"),tr("Спам"),tr("Дезинформация"),
        tr("Авторские права"),tr("Оскорбительный контент"),tr("Незаконный контент"),tr("Не воспроизводится"),tr("Низкое качество"),
        tr("Не соответствует запросу"),tr("Имитация личности"),tr("Другое"))
    var index by remember {mutableIntStateOf(-1)}
    var busy by remember {mutableStateOf(false)}
    var err by remember {mutableStateOf<String?>(null)}
    AlertDialog(onDismissRequest={if(!busy)onDismiss()},title={Text(tr("Жалоба в KLIPY"))},
        text={
            Column(Modifier.heightIn(max=360.dp).verticalScroll(rememberScrollState())) {
                Text(tr("KLIPY получит ваш IP-адрес, идентификатор GIF, выбранную причину и случайный ID устройства. Не передаётся переписка BAG."))
                choices.forEachIndexed{i,s ->
                    Row(Modifier.fillMaxWidth().clickable(enabled=!busy){index=i},verticalAlignment=Alignment.CenterVertically){
                        RadioButton(index==i,{index=i},enabled=!busy);Text(s)
                    }
                }
                err?.let{Text(it,color=MaterialTheme.colorScheme.error)}
            }
        },
        confirmButton={TextButton(onClick={
            if(index !in KlipyProtocol.reasons.indices || busy)return@TextButton
            busy=true;err=null
            scope.launch{
                try{
                    val auth=keyForReport() ?: run{err=tr("Доступ к KLIPY недоступен. Подключите каталог или обратитесь к владельцу BAG.");return@launch}
                    val id=withContext(Dispatchers.IO){store.customer()}
                    if(api.report(auth,id,slug,KlipyProtocol.reasons[index])){onResult(tr("Жалоба отправлена в KLIPY."));onDismiss()}
                    else err=tr("Не удалось отправить жалобу.")
                }catch(e:CancellationException){throw e}
                catch(e:Exception){err=providerError(e)}
                finally{busy=false}
            }
        },enabled=index>=0&&!busy){Text(if(busy)tr("Отправка…") else tr("Отправить жалобу"))}},
        dismissButton={TextButton(onDismiss,enabled=!busy){Text(tr("Отмена"))}})
}


/** No persistent cache. The provider URL is validated immediately before
 * each direct request, and only visible lifecycle-active content requests media. */
private data class KlipyImageState(val image: Drawable? = null, val failed: Boolean = false, val aspect: Float = 1f)

@Composable
private fun KlipyImage(
    api: KlipyClient, url: String, format: String, modifier: Modifier, canLoad: () -> Boolean,
    thumbnailOnly: Boolean = true, category: Boolean = false, crop: Boolean = false,
    onLoaded: (Boolean) -> Unit = {}, onAspect: (Float) -> Unit = {},
) {
    val ctx = LocalContext.current
    val owner = LocalLifecycleOwner.current.lifecycle
    val latestCanLoad by rememberUpdatedState(canLoad)
    val loadedCallback by rememberUpdatedState(onLoaded)
    val aspectCallback by rememberUpdatedState(onAspect)
    val animated = format == "gif"
    var active by remember(owner) { mutableStateOf(owner.currentState.isAtLeast(Lifecycle.State.STARTED)) }
    var retry by remember(url) { mutableIntStateOf(0) }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, _ -> active = owner.currentState.isAtLeast(Lifecycle.State.STARTED) }
        owner.addObserver(observer)
        onDispose { owner.removeObserver(observer) }
    }
    val state by produceState(KlipyImageState(), url, format, category, active, retry) {
        value = KlipyImageState()
        if (!mayLoadKlipyMedia(latestCanLoad(), active)) return@produceState
        try {
            val result = klipyMediaSlots.withPermit {
                if (!latestCanLoad()) return@withPermit null
                val bytes = if (category) api.categoryMedia(url, format) else api.media(url, animated, thumbnailOnly)
                withContext(Dispatchers.Default) {
                    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
                    val maxDimension = if (category) KlipyProtocol.MAX_CATEGORY_DIMENSION else 1024
                    require(opts.outWidth in 1..maxDimension && opts.outHeight in 1..maxDimension)
                    val mime = when (format) {
                        "jpg", "jpeg" -> "image/jpeg"; "png" -> "image/png"
                        "webp" -> "image/webp"; else -> "image/gif"
                    }
                    if (category) require(opts.outMimeType in KlipyProtocol.categoryImageMimeTypes)
                    else require(opts.outMimeType == mime)
                    val drawable = if (Build.VERSION.SDK_INT >= 28) {
                        ImageDecoder.decodeDrawable(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { decoder, info, _ ->
                            val size = info.size
                            val scale = ((if (thumbnailOnly) 320f else 480f) / maxOf(size.width, size.height)).coerceAtMost(1f)
                            decoder.setTargetSize((size.width * scale).toInt().coerceAtLeast(1), (size.height * scale).toInt().coerceAtLeast(1))
                        }
                    } else {
                        val options = BitmapFactory.Options().apply {
                            inSampleSize = app.bag.messenger.data.BoundedImages.sampleSize(opts.outWidth, opts.outHeight, if (thumbnailOnly) 320 else 480) ?: 1
                        }
                        BitmapDrawable(ctx.resources, requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)))
                    }
                    KlipyImageState(drawable, aspect = klipyAspect(opts.outWidth, opts.outHeight))
                }
            }
            if (latestCanLoad() && result != null) value = result
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { value = KlipyImageState(failed = true) }
    }
    LaunchedEffect(state.image, state.failed) {
        loadedCallback(state.image != null)
        if (state.image != null) aspectCallback(state.aspect)
    }
    Box(modifier, contentAlignment = Alignment.Center) {
        val drawable = state.image
        when {
            drawable != null -> {
                AndroidView(factory = { ImageView(it).apply {
                    scaleType = if (crop) ImageView.ScaleType.CENTER_CROP else ImageView.ScaleType.FIT_CENTER
                    if (!thumbnailOnly) contentDescription = tr("Анимированный GIF")
                } },
                    modifier = Modifier.fillMaxSize(), update = { view ->
                        if (view.drawable !== drawable) {
                            view.setImageDrawable(drawable)
                            if (Build.VERSION.SDK_INT >= 28 && (animated || category) && owner.currentState.isAtLeast(Lifecycle.State.RESUMED))
                                (drawable as? AnimatedImageDrawable)?.start()
                        }
                    })
                DisposableEffect(drawable, owner) {
                    val watcher = LifecycleEventObserver { _, event ->
                        if (Build.VERSION.SDK_INT >= 28 && drawable is AnimatedImageDrawable) {
                            if (event == Lifecycle.Event.ON_RESUME && (animated || category)) drawable.start()
                            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) drawable.stop()
                        }
                    }
                    owner.addObserver(watcher)
                    onDispose { owner.removeObserver(watcher); if (Build.VERSION.SDK_INT >= 28) (drawable as? AnimatedImageDrawable)?.stop() }
                }
                if (animated && Build.VERSION.SDK_INT < 28 && !thumbnailOnly) Text(tr("Первый кадр"), Modifier.align(Alignment.TopEnd)
                    .background(Color.Black.copy(alpha = .65f)).padding(4.dp), color = Color.White, style = MaterialTheme.typography.labelSmall)
            }
            state.failed -> when {
                category -> KlipyCategoryPlaceholder()
                thumbnailOnly -> Text(tr("Недоступно"), style = MaterialTheme.typography.labelSmall)
                else -> TextButton({ retry++ }) { Text(tr("Повторить")) }
            }
            else -> CircularProgressIndicator(Modifier.size(if (thumbnailOnly) 20.dp else 28.dp))
        }
    }
}
