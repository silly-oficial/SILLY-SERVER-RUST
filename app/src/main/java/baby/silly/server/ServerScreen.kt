package baby.silly.server

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val blue = Color(0xFF0877E8)
private val ink = Color(0xFF081421)
private val muted = Color(0xFF2F4B60)
private val black = Color(0xFF111214)
private val glassShape = RoundedCornerShape(22.dp)

internal val serverColors = lightColorScheme(
    primary = blue, onPrimary = Color.White, surface = Color(0xFFF5F8FC),
    onSurface = ink, onSurfaceVariant = muted, background = Color(0xFFEFF4FA),
)

private val baseTypography = Typography()
internal val serverTypography = Typography(
    headlineMedium = baseTypography.headlineMedium.copy(
        fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.SemiBold,
        fontSize = 31.sp, letterSpacing = (-0.9).sp,
    ),
    titleLarge = baseTypography.titleLarge.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.3).sp),
    titleMedium = baseTypography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
    labelLarge = baseTypography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
)

@Composable
internal fun ServerScreen(
    status: ServerStatus, videos: List<VideoDocument>, missing: Set<Long>,
    connections: ConnectionStatus, viewers: Int, batteryExempt: Boolean, insets: PaddingValues,
    requestBatteryExemption: () -> Unit, saveLimit: (Int) -> Unit,
    copy: (String) -> Unit, remove: (Long) -> Unit,
) {
    val address = (status as? ServerStatus.Online)?.address
    var editLimit by rememberSaveable { mutableStateOf(false) }
    if (editLimit) ConnectionLimitDialog(connections.limit, { editLimit = false }) {
        saveLimit(it)
        editLimit = false
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.padding(insets).widthIn(max = 620.dp).fillMaxSize().padding(horizontal = 18.dp),
        ) {
            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(top = 20.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item {
                    Column(Modifier.padding(bottom = 5.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(
                            painterResource(R.drawable.silly_mark), contentDescription = null, tint = Color.Unspecified,
                            modifier = Modifier.size(44.dp).clip(RoundedCornerShape(13.dp)),
                        )
                        Text("Silly Server", style = MaterialTheme.typography.headlineMedium, color = ink)
                    }
                }
                if (!batteryExempt) item { BatteryBanner(requestBatteryExemption) }
                item { ConnectionCard(status, connections, viewers) { editLimit = true } }
                item {
                    Text("Vídeos MP4", style = MaterialTheme.typography.titleLarge, color = ink,
                        modifier = Modifier.padding(top = 7.dp))
                }
                if (videos.isEmpty()) {
                    item {
                        Column(Modifier.fillMaxWidth().glass().padding(16.dp)) {
                            Text("Nenhum MP4 selecionado.", color = muted, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
                items(videos, key = { it.id }) { video ->
                    VideoCard(video, address, video.id in missing, copy, remove)
                }
            }
        }
    }
}

@Composable
internal fun ServerActions(status: ServerStatus, toggle: () -> Unit, add: () -> Unit) {
    val running = status == ServerStatus.Connecting || status is ServerStatus.Online
    Box(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 18.dp), contentAlignment = Alignment.Center) {
        Row(
            Modifier.widthIn(max = 584.dp).fillMaxWidth().padding(bottom = 10.dp).shadow(12.dp, RoundedCornerShape(28.dp))
                .background(Color.White.copy(alpha = .84f), RoundedCornerShape(28.dp))
                .border(1.dp, Color.White, RoundedCornerShape(28.dp)).padding(5.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            Button(
                onClick = toggle, modifier = Modifier.weight(1.25f), shape = CircleShape,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                colors = ButtonDefaults.buttonColors(containerColor = black, contentColor = Color.White),
            ) {
                Icon(if (running) Icons.Filled.Close else Icons.Filled.PlayArrow, null, Modifier.size(17.dp))
                Spacer(Modifier.width(4.dp))
                Text(if (running) "Parar Servidor" else "Iniciar Servidor")
            }
            TextButton(
                onClick = add, modifier = Modifier.weight(1f)
                    .background(Color(0xFFF0F2F5), CircleShape),
                contentPadding = PaddingValues(horizontal = 7.dp, vertical = 10.dp),
                colors = ButtonDefaults.textButtonColors(contentColor = ink),
            ) {
                Icon(Icons.Filled.Add, null, Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("Adicionar MP4")
            }
        }
    }
}

@Composable
internal fun SkyBackdrop() {
    Canvas(Modifier.fillMaxSize()) {
        val skyHeight = minOf(size.height, 630.dp.toPx())
        drawRect(Color(0xFFF2F4F8))
        drawRect(Brush.verticalGradient(
            0f to Color(0xFF107CD8), .27f to Color(0xFF79B9E9),
            .60f to Color(0xFFC1D9ED), 1f to Color(0xFFF2F4F8), endY = skyHeight,
        ))
        drawRect(Brush.radialGradient(
            listOf(Color(0xFFE1F2FF).copy(alpha = .65f), Color.Transparent),
            center = Offset(size.width * .94f, skyHeight * .31f), radius = size.width * .72f,
        ))
        drawRect(Brush.radialGradient(
            listOf(Color(0xFFF4F8FF).copy(alpha = .62f), Color.Transparent),
            center = Offset(size.width * .14f, skyHeight * .63f), radius = size.width * .75f,
        ))
    }
}

private fun Modifier.glass() = clip(glassShape)
    .background(Brush.verticalGradient(listOf(Color.White.copy(alpha = .43f), Color.White.copy(alpha = .72f))))
    .border(1.dp, Color.White.copy(alpha = .74f), glassShape)

@Composable
private fun ConnectionCard(status: ServerStatus, connections: ConnectionStatus, viewers: Int, editLimit: () -> Unit) {
    val label = when (status) {
        ServerStatus.Offline -> "Servidor parado"
        ServerStatus.Connecting -> "Conectando"
        is ServerStatus.Online -> "Online"
        is ServerStatus.Error -> "Erro"
    }
    val indicator = when (status) {
        ServerStatus.Offline -> muted
        ServerStatus.Connecting -> blue
        is ServerStatus.Online -> Color(0xFF13764E)
        is ServerStatus.Error -> Color(0xFF9C283D)
    }
    Column(Modifier.fillMaxWidth().glass().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(38.dp).background(blue, CircleShape), contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.Lock, null, Modifier.size(18.dp), tint = Color.White)
            }
            Spacer(Modifier.width(10.dp))
            Column {
                Text("Túnel HTTPS", style = MaterialTheme.typography.titleMedium, color = ink)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.size(7.dp).background(indicator, CircleShape))
                    Text(label, style = MaterialTheme.typography.bodyMedium, color = indicator)
                }
            }
        }
        when (status) {
            ServerStatus.Offline -> Unit
            ServerStatus.Connecting -> LinearProgressIndicator(Modifier.fillMaxWidth().clip(CircleShape))
            is ServerStatus.Online -> {
                Text(status.address, style = MaterialTheme.typography.bodyMedium, color = ink,
                    modifier = Modifier.fillMaxWidth().background(Color.White.copy(alpha = .56f), RoundedCornerShape(13.dp)).padding(10.dp))
                Text("A URL muda ao reiniciar o túnel.", style = MaterialTheme.typography.bodySmall, color = muted)
            }
            is ServerStatus.Error -> Text(status.message, color = ink)
        }
        HorizontalDivider(color = Color.White.copy(alpha = .70f))
        Text("Espectadores recentes: $viewers", style = MaterialTheme.typography.titleMedium, color = ink)
        Text("Estimativa dos últimos $viewerWindowSeconds segundos.", style = MaterialTheme.typography.bodySmall, color = muted)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${connections.active} de ${connections.limit} transferências em andamento",
                modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = muted)
            TextButton(onClick = editLimit) { Text("Alterar limite") }
        }
    }
}

@Composable
private fun BatteryBanner(requestExemption: () -> Unit) {
    Column(Modifier.fillMaxWidth().glass().padding(horizontal = 16.dp, vertical = 9.dp)) {
        Text("Otimização de bateria ativa", style = MaterialTheme.typography.titleMedium, color = ink)
        Text("Permita que o servidor continue em segundo plano.", style = MaterialTheme.typography.bodySmall, color = muted)
        TextButton(onClick = requestExemption) { Text("Ajustar bateria") }
    }
}

@Composable
private fun ConnectionLimitDialog(current: Int, dismiss: () -> Unit, save: (Int) -> Unit) {
    var input by rememberSaveable(current) { mutableStateOf(current.toString()) }
    val limit = input.toIntOrNull()?.takeIf { it in 1..maxConnectionLimit }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text("Limite de transmissões") },
        text = {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it.filter { digit -> digit in '0'..'9' }.take(2) },
                label = { Text("Máximo simultâneo") },
                supportingText = { Text("De 1 a $maxConnectionLimit") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true,
            )
        },
        confirmButton = { TextButton(enabled = limit != null, onClick = { limit?.let(save) }) { Text("Salvar") } },
        dismissButton = { TextButton(onClick = dismiss) { Text("Cancelar") } },
    )
}

@Composable
private fun VideoCard(video: VideoDocument, address: String?, missing: Boolean, copy: (String) -> Unit, remove: (Long) -> Unit) {
    Row(
        Modifier.fillMaxWidth().glass().padding(start = 14.dp, top = 12.dp, end = 8.dp, bottom = 7.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(Modifier.size(36.dp).background(blue, CircleShape), contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.PlayArrow, null, Modifier.size(21.dp), tint = Color.White)
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(video.name, style = MaterialTheme.typography.titleMedium, color = ink,
                modifier = Modifier.padding(top = 5.dp))
            if (missing) Text("Arquivo não encontrado", color = Color(0xFF9C283D),
                style = MaterialTheme.typography.bodySmall)
            TextButton(enabled = address != null && !missing, onClick = {
                address?.let { copy("$it/stream/${video.id}.mp4") }
            }, contentPadding = PaddingValues(horizontal = 0.dp)) {
                val iconColor = LocalContentColor.current
                Canvas(Modifier.size(16.dp)) {
                    val corners = CornerRadius(size.width * .11f)
                    val square = Size(size.width * .59f, size.height * .65f)
                    val stroke = Stroke(width = 1.35.dp.toPx())
                    drawRoundRect(iconColor, Offset(size.width * .11f, size.height * .08f), square, corners, style = stroke)
                    drawRoundRect(iconColor, Offset(size.width * .30f, size.height * .27f), square, corners, style = stroke)
                }
                Spacer(Modifier.width(7.dp))
                Text("Copiar Link MP4")
            }
        }
        IconButton(onClick = { remove(video.id) }) {
            Box(Modifier.size(33.dp).background(Color.White.copy(alpha = .71f), CircleShape), contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.Delete, "Remover ${video.name}", Modifier.size(17.dp), tint = muted)
            }
        }
    }
}
