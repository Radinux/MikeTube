package app.mikeneko.ui.components

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mikeneko.R
import app.mikeneko.data.Together
import app.mikeneko.data.room.Room
import app.mikeneko.data.room.RoomCode
import app.mikeneko.data.room.RoomPhase
import app.mikeneko.ui.icons.MkIcons
import app.mikeneko.ui.screens.SwitchRow
import app.mikeneko.ui.theme.Pelage
import app.mikeneko.ui.theme.Rounded
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning

/** On est dans une salle « Écouter ensemble » (4.18.0). */
@Composable
fun togetherNow(): Boolean = Together.room.collectAsState().value != null

/** Où en est la salle, en quelques mots : « Avec Léa, Tom ». */
@Composable
fun togetherText(room: Room): String = when {
    room.phase == RoomPhase.Connecting -> stringResource(R.string.together_connecting)
    room.phase == RoomPhase.Apart -> stringResource(R.string.together_apart)
    room.others.isEmpty() -> stringResource(R.string.together_alone)
    else -> stringResource(R.string.together_with, room.others.joinToString(", ") { it.name })
}

/** Sous les commandes du lecteur, à la place de la qualité du son : avec qui on écoute. Un appui ouvre la salle. */
@Composable
fun TogetherLine() {
    val room = Together.room.collectAsState().value ?: return
    Row(
        Modifier.clip(RoundedCornerShape(14.dp)).clickable(role = Role.Button) { Together.shown.value = true }.padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(MkIcons.People, null, tint = Pelage.RouxClair, modifier = Modifier.size(16.dp))
        Text(togetherText(room), Modifier.padding(start = 6.dp), color = Pelage.RouxClair, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** L'entrée dans « Écouter sur ». */
@Composable
fun TogetherRow(onOpen: () -> Unit) {
    val room = Together.room.collectAsState().value
    DeviceRow(MkIcons.People, stringResource(R.string.together_title), if (room == null) stringResource(R.string.together_text) else togetherText(room), active = room != null) {
        onOpen()
        Together.shown.value = true
    }
}

/** La fenêtre de la salle, posée une fois dans l'appli ; et la question quand une invitation est ouverte. */
@Composable
fun TogetherWindow() {
    val shown by Together.shown.collectAsState()
    val invited by Together.invited.collectAsState()
    val room by Together.room.collectAsState()
    val context = LocalContext.current
    invited?.let { code ->
        if (room?.code == code) {
            Together.invited.value = null
            Together.shown.value = true
        } else {
            AnimatedAlertDialog(
                onDismissRequest = { Together.invited.value = null },
                title = { Text(stringResource(R.string.together_invited_title), fontWeight = FontWeight.ExtraBold) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(RoomCode.shown(code), color = Pelage.RouxClair, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold)
                        NameField()
                        PrivateNote()
                    }
                },
                confirmButton = { close ->
                    TextButton(onClick = { Together.join(context, code); Together.shown.value = true; close() }) {
                        Text(stringResource(R.string.together_join), color = Pelage.RouxClair, fontWeight = FontWeight.ExtraBold)
                    }
                },
                dismissButton = { close -> TextButton(onClick = { close() }) { Text(stringResource(R.string.cancel), color = Pelage.Texte) } },
            )
        }
        return
    }
    if (!shown) return
    val current = room
    AnimatedAlertDialog(
        onDismissRequest = { Together.shown.value = false },
        title = { Text(stringResource(R.string.together_title), fontWeight = FontWeight.ExtraBold) },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (current == null) Outside() else Inside(current)
            }
        },
        confirmButton = { close -> TextButton(onClick = { close() }) { Text(stringResource(R.string.sync_close), color = Pelage.Texte) } },
        dismissButton = if (current == null) null else ({ _ ->
            TextButton(onClick = { Together.leave() }) { Text(stringResource(R.string.together_leave), color = Pelage.Rose, fontWeight = FontWeight.ExtraBold) }
        }),
    )
}

/** Pas encore de salle : en créer une, ou entrer dans une autre (le QR code d'abord, rien à taper). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Outside() {
    val context = LocalContext.current
    var typed by remember { mutableStateOf("") }
    fun enter(text: String) {
        val code = RoomCode.read(text)
        if (code == null) Toast.makeText(context, context.getString(R.string.together_code_invalid), Toast.LENGTH_SHORT).show() else Together.join(context, code)
    }
    Text(stringResource(R.string.together_text), color = Pelage.Texte, fontSize = 14.sp)
    NameField()
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Capsule(stringResource(R.string.together_create), selected = true, icon = MkIcons.People) { Together.create(context) }
        Capsule(stringResource(R.string.together_scan), icon = MkIcons.QrCode) { scanRoom(context, ::enter) }
    }
    Field(
        typed,
        stringResource(R.string.together_code_hint),
        KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false, imeAction = ImeAction.Go),
        onDone = { enter(typed) },
    ) { text ->
        // Une invitation collée entière entre toute seule
        val pasted = text.takeIf { it.length > typed.length + 1 }?.let(RoomCode::read)
        typed = pasted?.let(RoomCode::shown) ?: text.take(40)
        if (pasted != null) enter(pasted)
    }
    if (typed.isNotBlank()) Capsule(stringResource(R.string.together_join), selected = true) { enter(typed) }
    PrivateNote()
}

@Composable
private fun Inside(room: Room) {
    val context = LocalContext.current
    val empty = room.phase == RoomPhase.Empty
    Text(
        if (empty) stringResource(R.string.together_empty) else togetherText(room),
        color = if (empty) Pelage.Rose else Pelage.RouxClair, fontSize = 14.sp, fontWeight = FontWeight.Bold,
    )
    if (room.phase == RoomPhase.Apart) Capsule(stringResource(R.string.together_rejoin), selected = true, icon = MkIcons.Play) { Together.rejoin() }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        app.mikeneko.ui.tv.QrCode(RoomCode.link(room.code), Modifier.size(190.dp))
        Text(RoomCode.shown(room.code), color = Pelage.Texte, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold)
        Text(stringResource(R.string.together_show), color = Pelage.Gris, fontSize = 12.sp, textAlign = TextAlign.Center)
        Capsule(stringResource(R.string.together_invite), icon = MkIcons.ShareNodes) { invite(context, room.code) }
    }
    room.members.forEach { one ->
        val detail = listOfNotNull(
            stringResource(R.string.together_you).takeIf { one.key == room.me },
            stringResource(R.string.together_leads).takeIf { one.key == room.host },
        ).joinToString(" · ")
        Row(Modifier.fillMaxWidth().heightIn(min = 36.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(MkIcons.Person, null, tint = if (one.key == room.host) Pelage.RouxClair else Pelage.Texte, modifier = Modifier.size(20.dp))
            Text(one.name, Modifier.weight(1f).padding(horizontal = 12.dp), color = Pelage.Texte, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (detail.isNotEmpty()) Text(detail, color = Pelage.Gris, fontSize = 12.sp)
        }
    }
    if (room.leading) SwitchRow(MkIcons.Queue, stringResource(R.string.together_open), stringResource(R.string.together_open_text), room.open) { Together.setOpen(it) }
}

@Composable
private fun PrivateNote() = Text(stringResource(R.string.together_private), color = Pelage.Gris, fontSize = 12.sp)

@Composable
private fun NameField() {
    val context = LocalContext.current
    var name by remember { mutableStateOf(Together.name(context)) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.together_name), color = Pelage.Gris, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        Field(name, "", KeyboardOptions(imeAction = ImeAction.Done)) {
            name = it.take(24)
            Together.setName(context, name)
        }
    }
}

@Composable
private fun Field(value: String, hint: String, keyboard: KeyboardOptions, onDone: (() -> Unit)? = null, onChange: (String) -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Box(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(shape).background(Pelage.Nuit).border(1.5.dp, Pelage.Bord, shape).padding(horizontal = 16.dp, vertical = 12.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        BasicTextField(
            value = value,
            onValueChange = onChange,
            singleLine = true,
            textStyle = TextStyle(color = Pelage.Texte, fontSize = 16.sp, fontFamily = Rounded, fontWeight = FontWeight.Bold),
            cursorBrush = SolidColor(Pelage.RouxClair),
            keyboardOptions = keyboard,
            keyboardActions = KeyboardActions(onGo = { onDone?.invoke() }),
            modifier = Modifier.fillMaxWidth(),
            decorationBox = { inner ->
                if (value.isEmpty() && hint.isNotEmpty()) Text(hint, color = Pelage.Gris, fontSize = 15.sp)
                inner()
            },
        )
    }
}

/** Le lecteur de codes de Google Play (comme pour connecter une TV) : pas d'accès à l'appareil photo pour l'appli. */
private fun scanRoom(context: Context, onRead: (String) -> Unit) {
    val options = GmsBarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build()
    GmsBarcodeScanning.getClient(context, options).startScan()
        .addOnSuccessListener { onRead(it.rawValue.orEmpty()) }
        .addOnFailureListener { Toast.makeText(context, context.getString(R.string.tv_scan_failed), Toast.LENGTH_LONG).show() }
}

private fun invite(context: Context, code: String) {
    val text = context.getString(R.string.together_invite_text, RoomCode.shown(code)) + "\n" + RoomCode.link(code)
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    runCatching { context.startActivity(Intent.createChooser(send, context.getString(R.string.together_invite)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}
