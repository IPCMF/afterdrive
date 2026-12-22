package app.afterdrive.ui

import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.afterdrive.sync.WebSync
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Settings card: where the web app's encrypted copy goes, "Sync now", and the device setup QR code. */
@Composable
fun WebSyncCard() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val st by WebSync.status.collectAsState()
    var editing by remember { mutableStateOf(!WebSync.configured) }
    var repo by remember { mutableStateOf(WebSync.repo) }
    var token by remember { mutableStateOf("") }
    var showSetup by remember { mutableStateOf(false) }

    Column(
        Modifier.fillMaxWidth().raised().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text("Web app", color = C.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        Text("Optional. The app works fully without it.", color = C.dim, fontSize = 12.sp)
        Text("Uploads an encrypted copy of your trips on home Wi-Fi, for viewing in a browser. Only devices you set up can read it.",
            color = C.dim, fontSize = 12.sp)
        if (WebSync.configured) {
            Text(
                (if (st.lastOkMs > 0) "Last synced " + Fmt.date(st.lastOkMs) else "Not synced yet") +
                    (if (st.message.isNotBlank()) " · " + st.message else ""),
                color = if (st.message.startsWith("Sync failed") || st.message.contains("GitHub") || st.message.contains("Token")) C.red else C.text,
                fontSize = 13.sp,
            )
            Text(WebSync.repo, color = C.dim, fontSize = 12.sp)
        }
        if (editing) {
            Text("1. Your web page's repo", color = C.text, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            OutlinedTextField(repo, { repo = it }, label = { Text("GitHub repo (owner/name)") }, singleLine = true,
                modifier = Modifier.fillMaxWidth())
            Text("2. A token, so this phone can upload to it", color = C.text, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Text("GitHub's page opens filled in. Under Repository access, pick only this repo. Create the token, copy it and come back.",
                color = C.dim, fontSize = 12.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = {
                    runCatching { ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(WebSync.tokenUrl(repo)))) }
                        .onFailure { Toast.makeText(ctx, "No browser on this phone", Toast.LENGTH_SHORT).show() }
                }) { Text("Get a token") }
                OutlinedButton(onClick = {
                    val clip = ctx.getSystemService(android.content.ClipboardManager::class.java)?.primaryClip
                    val t = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(ctx)?.toString()?.trim().orEmpty()
                    if (t.startsWith("github_pat_") || t.startsWith("ghp_")) token = t
                    else Toast.makeText(ctx, "The clipboard doesn't hold a GitHub token", Toast.LENGTH_SHORT).show()
                }) { Text("Paste token") }
            }
            OutlinedTextField(token, { token = it }, label = { Text(if (WebSync.token.isBlank()) "Access token" else "Access token (leave blank to keep)") },
                singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    WebSync.repo = repo
                    if (token.isNotBlank()) WebSync.token = token
                    token = ""; editing = !WebSync.configured
                    if (WebSync.configured) app.afterdrive.sync.SyncJob.schedule(ctx)
                    if (WebSync.configured) scope.launch(Dispatchers.IO) { WebSync.run(ctx, force = true) }
                }) { Text("Save") }
                if (WebSync.configured) TextButton(onClick = { editing = false; repo = WebSync.repo; token = "" }) { Text("Cancel") }
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = !st.running, onClick = {
                    scope.launch {
                        val ok = withContext(Dispatchers.IO) { WebSync.run(ctx, force = true) }
                        Toast.makeText(ctx, if (ok) "Synced" else WebSync.status.value.message, Toast.LENGTH_SHORT).show()
                    }
                }) { Text(if (st.running) "Syncing…" else "Sync now") }
                OutlinedButton(onClick = { showSetup = true }) { Text("Set up a device") }
            }
            var pick by remember { mutableStateOf(false) }
            var interval by remember { mutableStateOf(WebSync.intervalMin) }
            Row(Modifier.fillMaxWidth().clickable { pick = true }.padding(vertical = 6.dp)) {
                Text("Automatic sync", color = C.text, fontSize = 14.sp, modifier = Modifier.weight(1f))
                Text(WebSync.INTERVALS.firstOrNull { it.first == interval }?.second ?: "Every $interval min",
                    color = C.chipText, fontSize = 14.sp)
            }
            Text(if (interval == WebSync.OVERNIGHT) "Around 3 AM, only if the phone is charging and on Wi-Fi. If it isn't, it waits for the next night."
                else if (interval > 0) "Only on Wi-Fi, and only when something changed. Android may delay it a little to save battery."
                else "Nothing uploads until you tap Sync now.", color = C.dim, fontSize = 12.sp)
            if (pick) AlertDialog(
                onDismissRequest = { pick = false },
                title = { Text("Automatic sync") },
                text = {
                    Column {
                        WebSync.INTERVALS.forEach { (m, label) ->
                            Row(Modifier.fillMaxWidth().clickable {
                                WebSync.intervalMin = m; interval = m; pick = false
                                app.afterdrive.sync.SyncJob.schedule(ctx)
                            }.padding(vertical = 10.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                androidx.compose.material3.RadioButton(selected = m == interval, onClick = null)
                                Text("  $label")
                            }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { pick = false }) { Text("Cancel") } },
            )
            TextButton(onClick = { editing = true }) { Text("Change repo or token", color = C.dim) }
        }
    }

    if (showSetup) SetupDialog(synced = st.lastOkMs > 0) { showSetup = false }
}

/** Two ways in: type the code (any computer), or scan the QR code (anything with a camera). */
@Composable
private fun SetupDialog(synced: Boolean, onClose: () -> Unit) {
    var qr by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onClose, containerColor = C.surface,
        title = { Text(if (qr) "Scan with the other device" else "Set up a device", color = C.text, fontSize = 18.sp) },
        text = {
            Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (qr) {
                    val bmp = remember { qrBitmap(WebSync.setupLink()) }
                    Image(bmp.asImageBitmap(), "Setup QR code", filterQuality = FilterQuality.None,
                        modifier = Modifier.size(260.dp).clip(RoundedCornerShape(8.dp)))
                } else {
                    Text("1. On the other device, open", color = C.dim, fontSize = 13.sp)
                    Text(WebSync.pagesUrl().removePrefix("https://"), color = C.text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Text("2. Type this code", color = C.dim, fontSize = 13.sp)
                    val code = remember { app.afterdrive.sync.SetupCode.pretty(WebSync.setupCode) }
                    Column(Modifier.fillMaxWidth().inset(12.dp).padding(vertical = 12.dp), horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally) {
                        // Two lines of two groups, so it fits small screens at a readable size.
                        listOf(code.take(9), code.drop(10)).forEach {
                            Text(it, color = C.text, fontSize = 24.sp, letterSpacing = 2.sp, maxLines = 1, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
                        }
                    }
                    if (!synced) Text("Tap Sync now first. The code works about a minute after the first sync.", color = C.amber, fontSize = 13.sp)
                }
                Text("Keep it private, like a password. Anyone who has it can read your trips.", color = C.dim, fontSize = 12.sp)
            }
        },
        dismissButton = { TextButton(onClick = { qr = !qr }) { Text(if (qr) "Type a code instead" else "Use a QR code instead", color = C.dim) } },
        confirmButton = { TextButton(onClick = onClose) { Text("Done", color = C.text) } },
    )
}

private fun qrBitmap(text: String): android.graphics.Bitmap {
    val m = com.google.zxing.qrcode.QRCodeWriter().encode(text, com.google.zxing.BarcodeFormat.QR_CODE, 0, 0,
        mapOf(com.google.zxing.EncodeHintType.MARGIN to 2))
    val bmp = android.graphics.Bitmap.createBitmap(m.width, m.height, android.graphics.Bitmap.Config.ARGB_8888)
    for (x in 0 until m.width) for (y in 0 until m.height)
        bmp.setPixel(x, y, if (m[x, y]) android.graphics.Color.BLACK else android.graphics.Color.WHITE)
    return bmp
}
