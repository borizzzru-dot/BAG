package app.bag.messenger.ui.chat

import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.widget.ImageView
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.bag.messenger.ui.common.LocalRepo
import app.bag.messenger.net.ConnState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.util.Locale

private val klipyMediaSlots = Semaphore(3)
private const val PRIVACY = "KLIPY получает ваш IP-адрес, запросы поиска, язык, случайный идентификатор этого устройства и события выбора GIF. BAG не передаёт ваши контакты, ID аккаунта, имена собеседников или переписку. GIF загружаются напрямую с KLIPY, не хранятся на сервере BAG. При отправке сохраняется точная ссылка с данными доставки KLIPY. Фильтрация контента включена."
private fun localeCode():String = Locale.getDefault().let { l ->
    val language = l.language.takeIf { it.length==2 } ?: "ru"
    val country = l.country.takeIf { it.length==2 } ?: "RU"
    language.lowercase(Locale.ROOT)+"_"+country.uppercase(Locale.ROOT)
}
private fun providerError(e:Throwable):String = if(e is KlipyLimited)
    "KLIPY ограничил число запросов. Повторите позже."
else "KLIPY временно недоступен или вернул неподдерживаемый формат. Проверьте ключ и соединение."

/** Dedicated external provider pane. Local emoji, stickers and GIFs are not
 * mixed in its results. A key alone is not consent to make any request. */
@Composable
internal fun KlipyGifPicker(onDismiss:()->Unit,onSend:(KlipyReference)->Unit) {
    val context=LocalContext.current
    val repo=LocalRepo.current
    val state by repo.state.collectAsStateWithLifecycle()
    val connection by repo.connection.collectAsStateWithLifecycle()
    val account = state.profile?.token
    val store=remember { KlipyKeyStore(context) }
    val api=remember { KlipyClient() }
    val scope=rememberCoroutineScope()
    var key by remember(account) { mutableStateOf(store.read()) }
    var managed by remember(account) { mutableStateOf(false) }
    var checking by remember(account) { mutableStateOf(false) }
    var keyInput by remember { mutableStateOf("") }
    var consent by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var activeQuery by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<KlipyResult>>(emptyList()) }
    var page by remember { mutableIntStateOf(0) }
    var next by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var selected by remember { mutableStateOf<KlipyResult?>(null) }
    var report by remember { mutableStateOf(false) }
    var lastRequest by remember { mutableLongStateOf(-10_000L) }

    // A provisioned key is deliberately retained only in this open picker.
    // The allowlist is rechecked each time; manual keys remain optional.
    LaunchedEffect(account, state.accountServer, connection) {
        if (repo.supportsManagedKlipy && connection == ConnState.ONLINE && key == null) {
            checking = true
            try {
                val issued = repo.managedKlipyKey()
                if (issued != null && repo.state.value.profile?.token == account) {
                    key = issued
                    managed = true
                }
            } finally { checking = false }
        } else if (managed && connection != ConnState.ONLINE) {
            key = null; managed = false; consent = false; results = emptyList(); selected = null
        }
    }
    LaunchedEffect(account) {
        consent = false; results = emptyList(); selected = null; page = 0; next = false
    }

    fun load(q:String,p:Int) {
        val auth=key ?:return
        if(!consent||loading||p !in 1..10)return
        val now=SystemClock.elapsedRealtime()
        if(now-lastRequest<1000L){error="Подождите секунду перед следующим запросом.";return}
        lastRequest=now; loading=true;error=null
        if(p==1){results=emptyList();page=0;next=false;activeQuery=q}
        scope.launch {
            try {
                val id=withContext(Dispatchers.IO){store.customer()}
                val result=api.results(auth,id,q,p,localeCode())
                // No re-ranking, deduplicating, mixing, or substituting results.
                results=if(p==1) result.items else results+result.items
                page=p;next=result.next&&p<10
            }catch(e:CancellationException){throw e}
            catch(e:Exception){error=providerError(e)}
            finally{loading=false}
        }
    }

    Dialog(onDismissRequest=onDismiss,properties=DialogProperties(usePlatformDefaultWidth=false)) {
        Surface(Modifier.fillMaxWidth().fillMaxHeight(.92f),shape=RoundedCornerShape(26.dp),
            color=MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxSize().padding(14.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                    Text("GIF из интернета · KLIPY",Modifier.weight(1f),style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.SemiBold)
                    TextButton(onDismiss){Text("Закрыть")}
                }
                Text("Powered by KLIPY · Независимое приложение BAG",style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                if(checking && key==null) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text("Проверяем автоматический доступ KLIPY…")
                    Spacer(Modifier.weight(1f))
                } else if(key==null) {
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                        Text("Каталог KLIPY не подключён",style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold)
                        Text("Если владелец BAG разрешил вашему аккаунту доступ, ключ будет получен автоматически. Можно также ввести собственный ключ. До согласия запросов к KLIPY не будет.")
                        OutlinedTextField(keyInput,{keyInput=it.take(200)},Modifier.fillMaxWidth(),
                            label={Text("Ключ API KLIPY")},singleLine=true,
                            visualTransformation=PasswordVisualTransformation(),
                            keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Password))
                        Button(onClick={
                            val value=keyInput.trim()
                            if(loading)return@Button
                            loading=true
                            scope.launch {
                                val ok=withContext(Dispatchers.IO){store.save(value)}
                                keyInput=""
                                if(ok){key=value;error=null}
                                else error="Не удалось безопасно сохранить ключ."
                                loading=false
                            }
                        },enabled=!loading&&KlipyProtocol.key(keyInput.trim())){Text("Сохранить ключ на устройстве")}
                        Text("Ключ защищается Android Keystore, не синхронизируется с другими устройствами и не включён в APK.",
                            style=MaterialTheme.typography.bodySmall)
                    }
                } else if(!consent) {
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                        Text("Перед подключением к KLIPY",style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold)
                        Text(PRIVACY)
                        Button(onClick={consent=true;load("",1)},enabled=!loading,modifier=Modifier.fillMaxWidth()){Text("Разрешить и открыть популярные GIF")}
                        TextButton(onDismiss){Text("Остаться без интернета")}
                        if (managed) Text("Доступ выдан аккаунту BAG. Ключ не сохраняется на устройстве.",style=MaterialTheme.typography.bodySmall)
                        if (!managed) TextButton(onClick={
                            loading=true
                            scope.launch {
                                if(withContext(Dispatchers.IO){store.clear()}){key=null;keyInput="";error=null}
                                else error="Не удалось удалить ключ."
                                loading=false
                            }
                        },enabled=!loading){Text("Удалить ключ и анонимный ID")}
                    }
                } else if(selected!=null) {
                    val item=selected!!
                    TextButton({if(!loading){selected=null;error=null}},enabled=!loading){Text("‹ К результатам KLIPY")}
                    Text(item.title,style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold)
                    if(item.credit.isNotBlank())Text("Источник: "+item.credit,style=MaterialTheme.typography.bodySmall)
                    Box(Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colorScheme.surfaceContainerLow),
                        contentAlignment=Alignment.Center) {
                        if(item.gifUrl!=null) KlipyImage(api,item.gifUrl,true,Modifier.fillMaxSize())
                        else Text("Этот формат недоступен",Modifier.padding(18.dp))
                    }
                    Button(onClick={
                        val auth=key ?:return@Button
                        val ref=item.reference() ?:return@Button
                        if(loading)return@Button
                        loading=true;error=null
                        scope.launch {
                            try {
                                val id=withContext(Dispatchers.IO){store.customer()}
                                // Register the user's actual selection, not an impression or a fake event.
                                if(api.share(auth,id,item.slug,activeQuery))onSend(ref)
                                else error="Не удалось подтвердить отправку GIF. Повторите позже."
                            }catch(e:CancellationException){throw e}
                            catch(e:Exception){error=providerError(e)}
                            finally{loading=false}
                        }
                    },enabled=!loading&&item.gifUrl!=null,modifier=Modifier.fillMaxWidth()) {
                        Text(if(loading)"Подтверждение…" else "Отправить GIF")
                    }
                    TextButton({report=true},enabled=!loading){Text("Пожаловаться на GIF")}
                    if(report)KlipyReportDialog(store,api,item.slug,onDismiss={report=false},onResult={error=it},keyForReport={key})
                } else {
                    OutlinedTextField(query,{query=it.take(120)},modifier=Modifier.fillMaxWidth(),
                        placeholder={Text("Search KLIPY")},singleLine=true,
                        keyboardOptions=KeyboardOptions(imeAction=ImeAction.Search),
                        keyboardActions=KeyboardActions(onSearch={load(query.trim(),1)}))
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        Button({load(query.trim(),1)},enabled=!loading,modifier=Modifier.weight(1f)){Text("Найти")}
                        OutlinedButton({query="";load("",1)},enabled=!loading,modifier=Modifier.weight(1f)){Text("Популярные")}
                    }
                    if(loading&&results.isEmpty()) LinearProgressIndicator(Modifier.fillMaxWidth())
                    if(!loading&&page>0&&results.isEmpty()) Text("Нет результатов KLIPY.")
                    LazyVerticalGrid(columns=GridCells.Adaptive(108.dp),modifier=Modifier.fillMaxWidth().weight(1f),
                        horizontalArrangement=Arrangement.spacedBy(7.dp),verticalArrangement=Arrangement.spacedBy(7.dp)) {
                        // Index preserves duplicates and supplied order rather than re-ranking/filtering.
                        items(results.size,key={it}) { idx ->
                            val item=results[idx]
                            Column(Modifier.clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh)
                                .clickable(enabled=!loading){selected=item;error=null},horizontalAlignment=Alignment.CenterHorizontally) {
                                Box(Modifier.fillMaxWidth().aspectRatio(1f),contentAlignment=Alignment.Center) {
                                    if(item.previewUrl!=null)KlipyImage(api,item.previewUrl,false,Modifier.fillMaxSize())
                                    else Text("GIF",style=MaterialTheme.typography.titleLarge)
                                }
                                Text(item.title,Modifier.padding(4.dp),style=MaterialTheme.typography.labelMedium,maxLines=2)
                                if(item.credit.isNotBlank())Text(item.credit,Modifier.padding(horizontal=4.dp),style=MaterialTheme.typography.labelSmall,maxLines=1)
                            }
                        }
                        if(next)item(span={GridItemSpan(maxLineSpan)}) {
                            OutlinedButton({load(activeQuery,page+1)},enabled=!loading,modifier=Modifier.fillMaxWidth()){
                                Text(if(loading)"Загрузка…" else "Ещё GIF KLIPY")
                            }
                        }
                    }
                    TextButton(onClick={consent=false;results=emptyList();next=false;page=0;error=null},enabled=!loading){
                        Text("Отключить внешний каталог")
                    }
                }
                error?.let { Text(it,color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodySmall) }
            }
        }
    }
}

/** Received URLs are untrusted. Even a validated URL never loads or animates
 * until the recipient explicitly requests external playback. */
@Composable
internal fun KlipyChatCard(ref:KlipyReference,enabled:Boolean=true) {
    val ctx=LocalContext.current
    val repo=LocalRepo.current
    val client=remember { KlipyClient() }
    val store=remember { KlipyKeyStore(ctx) }
    var allowed by remember(ref.mediaUrl){mutableStateOf(false)}
    var report by remember {mutableStateOf(false)}
    var status by remember {mutableStateOf<String?>(null)}
    val hasReportKey = remember(store) { store.read() != null }
    Column(Modifier.widthIn(max=260.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
        Text("GIF · KLIPY",style=MaterialTheme.typography.titleSmall,fontWeight=FontWeight.SemiBold)
        Text(ref.title,style=MaterialTheme.typography.bodyMedium)
        if(ref.credit.isNotBlank())Text("Источник: "+ref.credit,style=MaterialTheme.typography.bodySmall)
        if(allowed&&enabled){
            Box(Modifier.fillMaxWidth().height(190.dp).clip(RoundedCornerShape(14.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerLow)){
                KlipyImage(client,ref.mediaUrl,true,Modifier.fillMaxSize())
            }
            TextButton({allowed=false}){Text("Остановить")}
            TextButton(onClick={
                if(KlipyProtocol.mediaUrl(ref.mediaUrl,"gif"))
                    runCatching{ctx.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(ref.mediaUrl)))}
                        .onFailure{status="Не удалось открыть ссылку."}
            }){Text("Открыть ссылку KLIPY")}
        }else{
            Text("GIF находится на KLIPY. При загрузке сервис увидит ваш IP-адрес.",style=MaterialTheme.typography.bodySmall)
            Button({allowed=true},enabled=enabled){Text("Загрузить и воспроизвести")}
        }
        Text("Powered by KLIPY",style=MaterialTheme.typography.labelSmall)
        if(enabled && (hasReportKey || repo.supportsManagedKlipy))TextButton({report=true}){Text("Пожаловаться")}
        else if(enabled)Text("Для жалоб из BAG подключите KLIPY в панели GIF.",style=MaterialTheme.typography.labelSmall)
        status?.let{Text(it,style=MaterialTheme.typography.bodySmall)}
    }
    if(report)KlipyReportDialog(store,client,ref.slug,onDismiss={report=false},onResult={status=it},keyForReport={withContext(Dispatchers.IO){store.read()} ?: repo.managedKlipyKey()})
}

@Composable
private fun KlipyReportDialog(store:KlipyKeyStore,api:KlipyClient,slug:String,onDismiss:()->Unit,onResult:(String)->Unit,keyForReport:suspend ()->String?) {
    val scope=rememberCoroutineScope()
    val choices=listOf("Непристойный контент","Насилие","Ненависть","Преследование","Спам","Дезинформация",
        "Авторские права","Оскорбительный контент","Незаконный контент","Не воспроизводится","Низкое качество",
        "Не соответствует запросу","Имитация личности","Другое")
    var index by remember {mutableIntStateOf(-1)}
    var busy by remember {mutableStateOf(false)}
    var err by remember {mutableStateOf<String?>(null)}
    AlertDialog(onDismissRequest={if(!busy)onDismiss()},title={Text("Жалоба в KLIPY")},
        text={
            Column(Modifier.heightIn(max=360.dp).verticalScroll(rememberScrollState())) {
                Text("Будут отправлены идентификатор GIF, выбранная причина и случайный ID устройства. Не передаётся переписка BAG.")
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
                    val auth=keyForReport() ?: run{err="Доступ к KLIPY недоступен. Подключите каталог или обратитесь к владельцу BAG.";return@launch}
                    val id=withContext(Dispatchers.IO){store.customer()}
                    if(api.report(auth,id,slug,KlipyProtocol.reasons[index])){onResult("Жалоба отправлена в KLIPY.");onDismiss()}
                    else err="Не удалось отправить жалобу."
                }catch(e:CancellationException){throw e}
                catch(e:Exception){err=providerError(e)}
                finally{busy=false}
            }
        },enabled=index>=0&&!busy){Text(if(busy)"Отправка…" else "Отправить жалобу")}},
        dismissButton={TextButton(onDismiss,enabled=!busy){Text("Отмена")}})
}

/** No disk or media cache. Only bounded live bytes, in the composed card.
 * The URL is checked again immediately before the direct HTTPS request. */
private data class KlipyImageState(val image:Drawable?=null,val failed:Boolean=false)
@Composable
private fun KlipyImage(api:KlipyClient,url:String,animated:Boolean,modifier:Modifier) {
    val ctx=LocalContext.current
    val owner=LocalLifecycleOwner.current.lifecycle
    val state by produceState(KlipyImageState(),url,animated){
        value=KlipyImageState()
        try{
            val drawable=klipyMediaSlots.withPermit{
                val bytes=api.media(url,animated)
                withContext(Dispatchers.Default){
                    val opts=BitmapFactory.Options().apply{inJustDecodeBounds=true}
                    BitmapFactory.decodeByteArray(bytes,0,bytes.size,opts)
                    require(opts.outWidth in 1..1024 && opts.outHeight in 1..1024)
                    require(opts.outMimeType == (if(animated)"image/gif" else "image/jpeg"))
                    if(Build.VERSION.SDK_INT>=28){
                        ImageDecoder.decodeDrawable(ImageDecoder.createSource(ByteBuffer.wrap(bytes))){decoder,info,_ ->
                            val size=info.size
                            val scale=(480f/maxOf(size.width,size.height)).coerceAtMost(1f)
                            decoder.setTargetSize((size.width*scale).toInt().coerceAtLeast(1),(size.height*scale).toInt().coerceAtLeast(1))
                        }
                    }else BitmapDrawable(ctx.resources,requireNotNull(BitmapFactory.decodeByteArray(bytes,0,bytes.size)))
                }
            }
            value=KlipyImageState(drawable)
        }catch(e:CancellationException){throw e}
        catch(_:Exception){value=KlipyImageState(failed=true)}
    }
    Box(modifier,contentAlignment=Alignment.Center){
        val d=state.image
        when{
            d!=null -> {
                AndroidView(factory={ImageView(it).apply{scaleType=ImageView.ScaleType.FIT_CENTER}},modifier=Modifier.fillMaxSize(),
                    update={view->if(view.drawable!==d){view.setImageDrawable(d)
                        if(Build.VERSION.SDK_INT>=28&&animated&&owner.currentState.isAtLeast(Lifecycle.State.RESUMED))
                            (d as? AnimatedImageDrawable)?.start()
                    }})
                DisposableEffect(d,owner){
                    val observer=LifecycleEventObserver{_,e->
                        if(Build.VERSION.SDK_INT>=28&&(d is AnimatedImageDrawable)){
                            if(e==Lifecycle.Event.ON_RESUME&&animated)d.start()
                            if(e==Lifecycle.Event.ON_PAUSE||e==Lifecycle.Event.ON_STOP)d.stop()
                        }
                    }
                    owner.addObserver(observer)
                    onDispose{owner.removeObserver(observer);if(Build.VERSION.SDK_INT>=28)(d as? AnimatedImageDrawable)?.stop()}
                }
            }
            state.failed -> Text("Просмотр недоступен",Modifier.padding(5.dp),style=MaterialTheme.typography.labelMedium)
            else -> CircularProgressIndicator(Modifier.size(28.dp))
        }
    }
}
