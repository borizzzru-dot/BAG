@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package app.bag.messenger.ui.chat

import app.bag.messenger.i18n.tr

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.bag.messenger.data.Attachment
import app.bag.messenger.data.BoundedImages
import app.bag.messenger.data.Message
import app.bag.messenger.data.Polls
import app.bag.messenger.ui.common.LocalActions
import app.bag.messenger.ui.common.LocalRepo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.text.DateFormat
import java.util.Base64
import java.util.Calendar
import java.util.Date
import java.util.UUID

private data class Draft(val id: String = UUID.randomUUID().toString(), val label: String = "", val photo: String? = null)

/** Poll photos are compact JPEGs inside the encrypted poll itself. No external links,
 * public uploads or file permission are required. One bounded thumbnail per option. */
private fun importPollPhoto(context: Context, uri: Uri): String? = runCatching {
    val bounds=BitmapFactory.Options().apply { inJustDecodeBounds=true }
    context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it,null,bounds) }
    val sample=BoundedImages.sampleSize(bounds.outWidth,bounds.outHeight,640) ?: return@runCatching null
    var bmp=context.contentResolver.openInputStream(uri)?.use {
        BitmapFactory.decodeStream(it,null,BitmapFactory.Options().apply { inSampleSize=sample })
    } ?: return@runCatching null
    try {
        val rotation=runCatching {
            context.contentResolver.openInputStream(uri)?.use {
                when(android.media.ExifInterface(it).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION,1)) {
                    6->90f; 3->180f; 8->270f; else->0f
                }
            } ?: 0f
        }.getOrDefault(0f)
        if(rotation!=0f) {
            val next=Bitmap.createBitmap(bmp,0,0,bmp.width,bmp.height, Matrix().apply { postRotate(rotation) },true)
            if(next!==bmp) { bmp.recycle(); bmp=next }
        }
        for(q in listOf(85,70,55,40,25)) {
            val out=ByteArrayOutputStream()
            if(bmp.compress(Bitmap.CompressFormat.JPEG,q,out) && out.size() <= Polls.MAX_PHOTO_BASE64*3/4) {
                return@runCatching Polls.photo(Base64.getEncoder().encodeToString(out.toByteArray()))
            }
        }
        null
    } finally { bmp.recycle() }
}.getOrNull()

@Composable
private fun PollPhoto(encoded: String?, modifier: Modifier=Modifier) {
    val safe=Polls.photo(encoded) ?: return
    val image by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null,safe) {
        value=withContext(Dispatchers.IO) {
            runCatching { BoundedImages.decodeBytes(Base64.getDecoder().decode(safe),640)?.asImageBitmap() }.getOrNull()
        }
    }
    image?.let { Image(it,tr("Фото опроса"),modifier.clip(RoundedCornerShape(12.dp)),contentScale=ContentScale.Fit) }
}

@Composable
private fun PollSection(title:String, content:@Composable ColumnScope.()->Unit) {
    Surface(shape=RoundedCornerShape(20.dp),color=MaterialTheme.colorScheme.surfaceContainerHigh) {
        Column(Modifier.fillMaxWidth().padding(14.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            Text(title, color=MaterialTheme.colorScheme.primary,fontWeight=FontWeight.SemiBold,style=MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

@Composable
private fun PollSetting(title:String, detail:String, checked:Boolean, enabled:Boolean=true, update:(Boolean)->Unit) {
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end=10.dp)) {
            Text(title,style=MaterialTheme.typography.bodyLarge)
            Text(detail,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked=checked,onCheckedChange=update,enabled=enabled)
    }
}

private fun selectDeadline(ctx:Context, initial:Long?, selected:(Long)->Unit) {
    val c=Calendar.getInstance().apply { timeInMillis=initial ?: System.currentTimeMillis()+3600_000L }
    DatePickerDialog(ctx,{ _,y,m,d ->
        c.set(Calendar.YEAR,y); c.set(Calendar.MONTH,m); c.set(Calendar.DAY_OF_MONTH,d)
        TimePickerDialog(ctx,{ _,hour,minute ->
            c.set(Calendar.HOUR_OF_DAY,hour); c.set(Calendar.MINUTE,minute)
            c.set(Calendar.SECOND,0); c.set(Calendar.MILLISECOND,0)
            selected(c.timeInMillis)
        },c.get(Calendar.HOUR_OF_DAY),c.get(Calendar.MINUTE),true).show()
    },c.get(Calendar.YEAR),c.get(Calendar.MONTH),c.get(Calendar.DAY_OF_MONTH)).apply {
        datePicker.minDate=System.currentTimeMillis()
    }.show()
}

private fun formatDeadline(at:Long): String = DateFormat.getDateTimeInstance(DateFormat.MEDIUM,DateFormat.SHORT).format(Date(at))

/** Body of the draggable attachment dock's poll tab. Header/Create stay fixed while options scroll. */
@Composable
internal fun PollComposer(peerId:String,onCreated:()->Unit,modifier:Modifier=Modifier) {
    val repo=LocalRepo.current
    val context=LocalContext.current
    val actions=LocalActions.current
    val scope=rememberCoroutineScope()
    var question by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var questionPhoto by remember { mutableStateOf<String?>(null) }
    val options=remember { mutableStateListOf(Draft(),Draft()) }
    var names by remember { mutableStateOf(false) }
    var multiple by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    var changing by remember { mutableStateOf(true) }
    var shuffle by remember { mutableStateOf(false) }
    var quiz by remember { mutableStateOf(false) }
    var correct by remember { mutableStateOf<String?>(null) }
    var limited by remember { mutableStateOf(false) }
    var deadline by remember { mutableStateOf<Long?>(null) }
    var target by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val picker=rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        val slot=target; target=null
        if(uri!=null && slot!=null) {
            busy=true
            scope.launch {
                try {
                    val image=withContext(Dispatchers.IO) { importPollPhoto(context,uri) }
                    if(image==null) actions.toast(tr("Не удалось сжать фото опроса"))
                    else if(slot=="question") questionPhoto=image
                    else options.indexOfFirst { it.id==slot }.takeIf { it>=0 }?.let { i -> options[i]=options[i].copy(photo=image) }
                } finally { busy=false }
            }
        }
    }
    fun attach(slot:String) {
        target=slot
        picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }

    val valid=options.filter { it.label.isNotBlank() }
    val correctIndex=valid.indexOfFirst { it.id==correct }.takeIf { quiz && it>=0 }
    val config=Polls.Config(names,multiple,adding,changing,shuffle,correctIndex,deadline?.takeIf { limited })
    val canCreate=!busy && target==null && question.isNotBlank() && valid.size>=2 &&
        valid.map { it.label.trim().lowercase(java.util.Locale.ROOT) }.toSet().size==valid.size &&
        (!quiz || correctIndex!=null) && (!limited || (deadline ?: 0)>System.currentTimeMillis())
    Column(modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)) {
        Row(Modifier.fillMaxWidth().padding(horizontal=12.dp,vertical=4.dp),verticalAlignment=Alignment.CenterVertically) {
            Text(tr("Новый опрос"),Modifier.weight(1f),style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.SemiBold,maxLines=1,overflow=TextOverflow.Ellipsis)
            Button(onClick={
                if(repo.sendPoll(peerId,question,description,valid.map { Polls.DraftOption(it.label,it.photo) },config,questionPhoto)) onCreated()
                else actions.toast(tr("Проверьте вопрос, варианты и срок действия"))
            },enabled=canCreate) { Text(tr("Создать")) }
        }
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal=12.dp,vertical=8.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
            PollSection(tr("Вопрос")) {
                OutlinedTextField(question,{question=it.take(120)},Modifier.fillMaxWidth(),label={Text(tr("Задайте вопрос"))},maxLines=3)
                OutlinedTextField(description,{description=it.take(500)},Modifier.fillMaxWidth(),label={Text(tr("Описание (необязательно)"))},maxLines=4)
                Row(verticalAlignment=Alignment.CenterVertically) {
                    TextButton({attach("question")},enabled=!busy) { Icon(Icons.Outlined.AttachFile,null); Spacer(Modifier.width(6.dp)); Text(tr("Добавить фото к вопросу")) }
                    if(questionPhoto!=null) IconButton({questionPhoto=null}) { Icon(Icons.Default.Close,tr("Удалить фото вопроса")) }
                }
                PollPhoto(questionPhoto,Modifier.fillMaxWidth().heightIn(max=150.dp))
            }
            PollSection(tr("Варианты ответа")) {
                options.forEachIndexed { i, d ->
                    key(d.id) {
                        Column {
                            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                                Column {
                                    IconButton(onClick={if(i>0) { val prev=options[i-1]; options[i-1]=d; options[i]=prev }},enabled=i>0,modifier=Modifier.size(36.dp)) {
                                        Icon(Icons.Default.KeyboardArrowUp,tr("Поднять вариант ⟦1⟧", i+1))
                                    }
                                    IconButton(onClick={if(i<options.lastIndex) { val next=options[i+1]; options[i+1]=d; options[i]=next }},enabled=i<options.lastIndex,modifier=Modifier.size(36.dp)) {
                                        Icon(Icons.Default.KeyboardArrowDown,tr("Опустить вариант ⟦1⟧", i+1))
                                    }
                                }
                                if(quiz) RadioButton(correct==d.id,{correct=d.id},enabled=d.label.isNotBlank(),modifier=Modifier.size(36.dp))
                                OutlinedTextField(d.label,{options[i]=d.copy(label=it.take(60))},Modifier.weight(1f),label={Text(tr("Ответ ⟦1⟧", i+1))},maxLines=2)
                                IconButton({attach(d.id)},enabled=!busy,modifier=Modifier.size(44.dp)) { Icon(Icons.Outlined.AttachFile,tr("Фото варианта ⟦1⟧", i+1)) }
                                if(options.size>2) IconButton({options.removeAt(i); if(correct==d.id) correct=null},modifier=Modifier.size(36.dp)) { Icon(Icons.Default.Close,tr("Удалить вариант ⟦1⟧", i+1)) }
                            }
                            if(d.photo!=null) Row(verticalAlignment=Alignment.CenterVertically) {
                                PollPhoto(d.photo,Modifier.weight(1f).height(100.dp))
                                IconButton({options[i]=d.copy(photo=null)}) { Icon(Icons.Default.Close,tr("Удалить фото варианта ⟦1⟧", i+1)) }
                            }
                        }
                    }
                }
                TextButton({options.add(Draft())},enabled=options.size<Polls.MAX_OPTIONS) {
                    Icon(Icons.Default.Add,null); Spacer(Modifier.width(6.dp)); Text(tr("Добавить ответ…"))
                }
                Text(tr("Можно добавить ещё ⟦1⟧ вариантов ответа.", Polls.MAX_OPTIONS-options.size),style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
            PollSection(tr("Настройки")) {
                PollSetting(tr("Имена участников"),tr("Показывать имена проголосовавших рядом с ответами. При отключении имена скрыты в интерфейсе, не гарантируется анонимность участников чата."),names){names=it}
                PollSetting(tr("Несколько ответов"),tr("Участники могут выбрать более одного варианта."),multiple){multiple=it}
                PollSetting(tr("Добавление вариантов"),tr("Участники могут предложить новые варианты до общего лимита."),adding){adding=it}
                PollSetting(tr("Изменение ответа"),tr("Участники могут изменить выбранный ответ."),changing){changing=it}
                PollSetting(tr("Случайный порядок"),tr("У каждого участника свой постоянный порядок ответов."),shuffle){shuffle=it}
                PollSetting(tr("Правильный ответ"),tr("Отметьте правильный вариант в списке выше."),quiz){quiz=it; if(!it) correct=null}
                if(quiz && correctIndex==null) Text(tr("Выберите правильный вариант в списке ответов."),color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodySmall)
                PollSetting(tr("Ограничение срока"),tr("Опрос завершится в заданные дату и время."),limited){
                    limited=it
                    if(it) selectDeadline(context,deadline){at->deadline=at} else deadline=null
                }
                if(limited) TextButton({selectDeadline(context,deadline){at->deadline=at}}) {
                    Text(deadline?.let(::formatDeadline) ?: tr("Выбрать дату и время"))
                }
                if(limited && deadline != null && deadline!! <= System.currentTimeMillis()) Text(tr("Укажите будущее время."),color=MaterialTheme.colorScheme.error)
                Text(tr("Расширенные функции доступнее в новой версии BAG. Старые версии видят обычный список исходных ответов."),style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if(busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
        }
    }
}

/** Fallback for old menu callers; the normal entry point lives in the expandable attachment dock. */
@Composable
internal fun PollFullDialog(peerId:String,onDismiss:()->Unit) {
    Dialog(onDismissRequest=onDismiss, properties=DialogProperties(usePlatformDefaultWidth=false,decorFitsSystemWindows=false)) {
        Surface(Modifier.fillMaxSize().statusBarsPadding().imePadding().navigationBarsPadding()) {
            Column {
                IconButton(onDismiss) { Icon(Icons.Default.Close,tr("Закрыть опрос")) }
                PollComposer(peerId,onDismiss,Modifier.weight(1f))
            }
        }
    }
}

@Composable
internal fun PollContent(m:Message,a:Attachment,onLong:()->Unit={}) {
    val repo=LocalRepo.current
    val actions=LocalActions.current
    val o=remember(a.extra) { runCatching { JSONObject(a.extra.orEmpty()) }.getOrNull() }
    if(o==null) { Text(tr("Не удалось открыть опрос")); return }
    val cfg=Polls.cfg(o)
    val me=repo.myId.orEmpty()
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(cfg.deadline) {
        while(cfg.deadline!=null && now<cfg.deadline) {
            delay((cfg.deadline-now).coerceIn(100L,30_000L)); now=System.currentTimeMillis()
        }
    }
    val closed=Polls.closed(o,now)
    val mine=Polls.ballot(o,me)
    val options=remember(a.extra,m.id,me) { Polls.displayOptions(o,m.id,me) }
    val ballots=remember(a.extra) { Polls.results(o) }
    val canVote=!closed && me.isNotBlank() && (cfg.changing || mine.isEmpty())
    var pendingChoices by remember(m.id) { mutableStateOf<Set<String>>(emptySet()) }
    LaunchedEffect(mine) { pendingChoices=mine }
    var showAdd by remember(m.id) { mutableStateOf(false) }
    var newOption by remember(m.id) { mutableStateOf("") }
    val correct=cfg.correct?.let { "o_$it" }
    Column(Modifier.widthIn(min=220.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
        Text(o.optString("q").take(120),fontWeight=FontWeight.SemiBold,
            modifier=Modifier.combinedClickable(onClick={},onLongClick=onLong))
        if(o.optString("desc").isNotBlank()) Text(o.optString("desc").take(500),style=MaterialTheme.typography.bodySmall)
        PollPhoto(o.optString("questionPhoto"),Modifier.fillMaxWidth().heightIn(max=180.dp))
        if(cfg.deadline!=null) Text(if(closed) tr("Опрос завершён") else tr("До ⟦1⟧", formatDeadline(cfg.deadline)),
            style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
        options.forEach { opt ->
            val voters=ballots.filterValues { opt.id in it }.keys
            val count=voters.size
            val selected=if(cfg.multiple) opt.id in pendingChoices else opt.id in mine
            val canSelect=canVote && !(cfg.multiple && !cfg.changing && mine.isNotEmpty())
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).combinedClickable(
                enabled=true,
                onClick={
                    if(!canSelect) return@combinedClickable
                    if(cfg.multiple) pendingChoices=if(opt.id in pendingChoices) pendingChoices-opt.id else pendingChoices+opt.id
                    else if(opt.id !in mine) {
                        if(!repo.votePoll(m.chatId,m.id,setOf(opt.id))) actions.toast(tr("Голос не принят: проверьте срок и настройки опроса"))
                    }
                },onLongClick=onLong
            ).padding(vertical=5.dp)) {
                Row(verticalAlignment=Alignment.CenterVertically) {
                    if(cfg.multiple) Checkbox(selected,null,enabled=canSelect,modifier=Modifier.size(32.dp))
                    else RadioButton(selected,null,enabled=canSelect,modifier=Modifier.size(32.dp))
                    Text(opt.label,Modifier.weight(1f).padding(horizontal=4.dp))
                    if(correct==opt.id && (mine.isNotEmpty() || closed)) Text("✓",color=MaterialTheme.colorScheme.primary)
                    Text("$count",style=MaterialTheme.typography.labelMedium)
                }
                PollPhoto(opt.photo,Modifier.fillMaxWidth().heightIn(max=160.dp).padding(start=32.dp))
                LinearProgressIndicator(progress={if(ballots.isEmpty()) 0f else count/ballots.size.toFloat()},modifier=Modifier.fillMaxWidth().padding(start=32.dp))
                if(cfg.names && voters.isNotEmpty()) Text(voters.sorted().take(20).joinToString(", "){id->repo.nameOf(id)} +
                    if(voters.size>20) " +${voters.size-20}" else "",Modifier.padding(start=32.dp),style=MaterialTheme.typography.labelSmall)
            }
        }
        if(cfg.multiple && canVote) Button(onClick={
            if(!repo.votePoll(m.chatId,m.id,pendingChoices)) actions.toast(tr("Голос не принят: проверьте срок и настройки опроса"))
        },enabled=pendingChoices!=mine && (pendingChoices.isNotEmpty() || (cfg.changing && mine.isNotEmpty())),modifier=Modifier.fillMaxWidth()) {
            Text(if(mine.isEmpty()) tr("Проголосовать") else tr("Изменить ответ"))
        }
        if(cfg.adding && !closed && options.size<Polls.MAX_OPTIONS) TextButton({showAdd=true}) { Text(tr("Добавить вариант")) }
        Text(tr("Голосов: ⟦1⟧", ballots.size),style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
        if(!cfg.changing && mine.isNotEmpty()) Text(tr("Ответ нельзя изменить"),style=MaterialTheme.typography.labelSmall)
    }
    if(showAdd) AlertDialog(onDismissRequest={showAdd=false},title={Text(tr("Новый вариант"))},
        text={OutlinedTextField(newOption,{newOption=it.take(60)},label={Text(tr("Ответ"))},modifier=Modifier.fillMaxWidth())},
        confirmButton={TextButton({
            if(repo.proposePollOption(m.chatId,m.id,newOption)) {showAdd=false;newOption=""}
            else actions.toast(tr("Не удалось добавить вариант: проверьте срок и лимит"))
        },enabled=newOption.isNotBlank() && options.none { it.label.equals(newOption.trim(),true) }){Text(tr("Добавить"))}},
        dismissButton={TextButton({showAdd=false}){Text(tr("Отмена"))}})
}
