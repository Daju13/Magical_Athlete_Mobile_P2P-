package com.magicalathlete.p2p.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.magicalathlete.p2p.model.BoardAnimationEvent
import com.magicalathlete.p2p.model.PrivatePlayerState
import com.magicalathlete.p2p.model.PublicGameState
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

private val boardCells = listOf(
    Color(0xFF4CA6E8), Color(0xFFE85EAE), Color(0xFFF4A62A), Color(0xFF65B94A),
    Color(0xFF4CA6E8), Color(0xFFE85E52), Color(0xFFE85EAE), Color(0xFFF4A62A),
    Color(0xFF65B94A), Color(0xFF4CA6E8), Color(0xFFE85E52), Color(0xFFE85EAE),
    Color(0xFFF4A62A), Color(0xFF65B94A), Color(0xFF4CA6E8), Color(0xFFE85EAE),
    Color(0xFFF4A62A), Color(0xFF65B94A), Color(0xFF4CA6E8), Color(0xFFE85E52),
    Color(0xFFE85EAE), Color(0xFFF4A62A), Color(0xFF65B94A), Color(0xFF4CA6E8),
    Color(0xFFE85EAE), Color(0xFFF4A62A), Color(0xFF65B94A), Color(0xFF4CA6E8),
    Color(0xFFE85EAE), Color(0xFFF4A62A), Color(0xFF65B94A)
)

@Composable
fun RaceTableScreen(
    playerState: PrivatePlayerState,
    publicState: PublicGameState,
    animationEvent: BoardAnimationEvent?,
    onAnimationFinished: () -> Unit,
    onRollDice: (Boolean, Boolean, Boolean) -> Unit,
    onPromptChoice: (String) -> Unit
) {
    val context = LocalContext.current
    val portraits = remember(publicState.players.map { it.activeRunner?.id }) {
        publicState.players.mapNotNull { p ->
            val id = p.activeRunner?.id ?: return@mapNotNull null
            val bitmap = runCatching {
                context.assets.open("runners/$id.png").use { BitmapFactory.decodeStream(it)?.asImageBitmap() }
            }.getOrNull()
            if (bitmap != null) id to bitmap else null
        }.toMap()
    }
    var doubleRocket by remember { mutableStateOf(false) }
    var dieValue by remember { mutableIntStateOf(0) }

    LaunchedEffect(animationEvent?.seqId) {
        if (animationEvent != null) {
            dieValue = animationEvent.dieValue ?: 0
            delay(1200)
            onAnimationFinished()
        }
    }

    Row(
        Modifier.fillMaxSize().background(Color(0xFF202629)).padding(8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(Modifier.weight(1f).fillMaxHeight()) {
            Canvas(Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                val outer = 8f
                drawRoundRect(Color(0xFF343A3B), size = size, cornerRadius = androidx.compose.ui.geometry.CornerRadius(28f))
                drawRoundRect(Color(0xFF171D20), topLeft = androidx.compose.ui.geometry.Offset(outer, outer), size = androidx.compose.ui.geometry.Size(w-outer*2, h-outer*2), cornerRadius = androidx.compose.ui.geometry.CornerRadius(24f))
                drawRoundRect(Color.White, topLeft = androidx.compose.ui.geometry.Offset(outer+10, outer+10), size = androidx.compose.ui.geometry.Size(w-(outer+10)*2, h-(outer+10)*2), cornerRadius = androidx.compose.ui.geometry.CornerRadius(22f), style = Stroke(5f))
                val left = outer + 22f
                val right = w - outer - 22f
                val top = outer + 22f
                val bottom = h - outer - 22f
                val cellW = (right-left)/12f
                val cellH = (bottom-top)/3.3f
                val centers = mutableListOf<androidx.compose.ui.geometry.Offset>()
                // 12 casas no topo, 3 na lateral direita, 12 embaixo e 4 na esquerda = 31.
                for (i in 0..11) centers.add(androidx.compose.ui.geometry.Offset(left+cellW*(i+0.5f), top+cellH*0.5f))
                for (i in 1..3) centers.add(androidx.compose.ui.geometry.Offset(right-cellW*0.5f, top+cellH*(0.5f+i)))
                for (i in 11 downTo 0) centers.add(androidx.compose.ui.geometry.Offset(left+cellW*(i+0.5f), bottom-cellH*0.5f))
                for (i in 2 downTo 1) centers.add(androidx.compose.ui.geometry.Offset(left+cellW*0.5f, top+cellH*(0.5f+i)))
                centers.take(31).forEachIndexed { index, c ->
                    val cw = if (index == 0) cellW*1.9f else cellW*0.94f
                    val ch = cellH*0.88f
                    val bg = when (index) { 0 -> Color(0xFF4CA6E8); 30 -> Color(0xFFE85E52); else -> boardCells[index % boardCells.size] }
                    drawRoundRect(bg, topLeft=androidx.compose.ui.geometry.Offset(c.x-cw/2,c.y-ch/2), size=androidx.compose.ui.geometry.Size(cw,ch), cornerRadius=androidx.compose.ui.geometry.CornerRadius(2f))
                    drawRoundRect(Color(0xFF202629), topLeft=androidx.compose.ui.geometry.Offset(c.x-cw/2,c.y-ch/2), size=androidx.compose.ui.geometry.Size(cw,ch), cornerRadius=androidx.compose.ui.geometry.CornerRadius(2f), style=Stroke(2.5f))
                    if (index == 0 || index == 30 || index % 5 == 0) {
                        drawContext.canvas.nativeCanvas.drawText(if(index==0) "START" else if(index==30) "FINISH" else index.toString(), c.x, c.y+cellH*0.12f, android.graphics.Paint().apply { color=android.graphics.Color.DKGRAY; textSize=cellH*0.36f; textAlign=android.graphics.Paint.Align.CENTER; isFakeBoldText=true })
                    }
                }
                val titlePaint=android.graphics.Paint().apply { color=android.graphics.Color.WHITE; textSize=cellH*0.95f; textAlign=android.graphics.Paint.Align.CENTER; isFakeBoldText=true }
                drawContext.canvas.nativeCanvas.drawText("MILD MILE", w*0.49f, h*0.54f, titlePaint)
                drawContext.canvas.nativeCanvas.drawText("CORRIDA ${publicState.raceNumber}/${publicState.maxRaces}", w*0.49f, h*0.64f, android.graphics.Paint().apply { color=android.graphics.Color.LTGRAY; textSize=cellH*0.25f; textAlign=android.graphics.Paint.Align.CENTER })
                publicState.players.filter { it.activeRunner != null && !it.eliminated }.forEach { p ->
                    val index=p.position.coerceIn(0,30)
                    val c=centers.getOrNull(index) ?: return@forEach
                    val bitmap=portraits[p.activeRunner!!.id]
                    val sizePx=cellH*0.78f
                    if(bitmap!=null) {
                        drawImage(bitmap, dstOffset=androidx.compose.ui.unit.IntOffset((c.x-sizePx/2).roundToInt(),(c.y-sizePx/2).roundToInt()), dstSize=androidx.compose.ui.unit.IntSize(sizePx.roundToInt(),sizePx.roundToInt()))
                    } else {
                        drawCircle(Color.White, radius=cellH*0.28f, center=c)
                    }
                    if(p.id==publicState.currentTurnPlayerId) drawCircle(Color(0xFFFFE36E), radius=cellH*0.48f, center=c, style=Stroke(4f))
                }
            }

            // Ações aparecem somente no dispositivo do jogador da vez, no miolo livre do tabuleiro.
            if (playerState.isMyTurn) {
                Card(
                    Modifier.align(Alignment.Center).widthIn(max=250.dp),
                    colors=CardDefaults.cardColors(containerColor=Color(0xEE172126)),
                    border=androidx.compose.foundation.BorderStroke(2.dp, Color(0xFFFFD54F)),
                    shape=RoundedCornerShape(16.dp)
                ) {
                    Column(Modifier.padding(12.dp), horizontalAlignment=Alignment.CenterHorizontally, verticalArrangement=Arrangement.spacedBy(6.dp)) {
                        Text("SUA VEZ!", color=Color(0xFFFFD54F), fontWeight=FontWeight.Black, fontSize=17.sp)
                        if (playerState.pendingRoll != null) {
                            Text("Resultado: ${playerState.pendingRoll}", color=Color.White, fontSize=18.sp, fontWeight=FontWeight.Bold)
                            Text("${playerState.rerollsLeft} rerrolagem(ns)", color=Color.LightGray, fontSize=11.sp)
                            Button(onClick={ onPromptChoice("ACCEPT_ROLL") }, modifier=Modifier.fillMaxWidth()) { Text("MANTER") }
                            if(playerState.rerollsLeft>0) OutlinedButton(onClick={onRollDice(true,playerState.pendingDoubleRocket,false)}, modifier=Modifier.fillMaxWidth()) { Text("RERROLAR") }
                        } else if (playerState.pendingPrompt != null) {
                            Text(playerState.pendingPrompt!!.title, color=Color.White, fontSize=13.sp)
                            playerState.pendingPrompt!!.choices.forEach { choice ->
                                Button(onClick={onPromptChoice(choice.id)}, modifier=Modifier.fillMaxWidth()) { Text(choice.label, fontSize=11.sp) }
                            }
                        } else {
                            if(playerState.effectiveRunnerId=="rocket_scientist" || playerState.activeRunner?.id=="rocket_scientist") {
                                Row(verticalAlignment=Alignment.CenterVertically) {
                                    Checkbox(checked=doubleRocket,onCheckedChange={doubleRocket=it})
                                    Text("Dobrar movimento", color=Color.White, fontSize=11.sp)
                                }
                            }
                            Button(onClick={onRollDice(false,doubleRocket,false);doubleRocket=false}, modifier=Modifier.fillMaxWidth().height(48.dp), colors=ButtonDefaults.buttonColors(containerColor=Color(0xFFFFC928))) {
                                Text("🎲 ROLAR DADO", color=Color(0xFF202020), fontWeight=FontWeight.Black)
                            }
                            if(playerState.effectiveRunnerId=="legs" || playerState.activeRunner?.id=="legs") {
                                OutlinedButton(onClick={onRollDice(false,false,true)}, modifier=Modifier.fillMaxWidth()) { Text("TROTE • MOVER 5") }
                            }
                        }
                    }
                }
            } else if (dieValue > 0) {
                Surface(Modifier.align(Alignment.Center), color=Color(0xEEFFFFFF), shape=RoundedCornerShape(14.dp)) {
                    Text("🎲  $dieValue", Modifier.padding(18.dp), color=Color(0xFF202020), fontWeight=FontWeight.Black, fontSize=26.sp)
                }
            }
        }

        Card(Modifier.width(190.dp).fillMaxHeight(), colors=CardDefaults.cardColors(containerColor=Color(0xFF171D20)), shape=RoundedCornerShape(14.dp)) {
            Column(Modifier.fillMaxSize().padding(10.dp), verticalArrangement=Arrangement.spacedBy(7.dp)) {
                Text("MILD MILE", color=Color(0xFFFFD54F), fontWeight=FontWeight.Black, fontSize=14.sp)
                Text("Corrida ${publicState.raceNumber}/${publicState.maxRaces}", color=Color.LightGray, fontSize=11.sp)
                Divider(color=Color.DarkGray)
                Text("JOGADORES", color=Color(0xFF8ED7F5), fontWeight=FontWeight.Bold, fontSize=10.sp)
                publicState.players.forEach { p ->
                    Text("${p.activeRunner?.name ?: p.name}", color=Color.White, fontSize=11.sp, fontWeight=FontWeight.Bold, maxLines=1)
                    Text(if(p.eliminated) "Eliminado" else "Casa ${p.position} • ${p.points} pts", color=Color.LightGray, fontSize=9.sp)
                }
                Divider(color=Color.DarkGray)
                Text("EVENTOS", color=Color(0xFFFFD54F), fontWeight=FontWeight.Bold, fontSize=11.sp)
                publicState.logs.take(12).forEach { line ->
                    Text(line, color=Color(0xFFE2E2E2), fontSize=9.sp, lineHeight=11.sp, maxLines=3)
                }
            }
        }
    }
}
