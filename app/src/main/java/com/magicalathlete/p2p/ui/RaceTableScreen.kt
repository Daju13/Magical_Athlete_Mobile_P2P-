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
            val image = runCatching { context.assets.open("runners/$id.png").use { BitmapFactory.decodeStream(it)?.asImageBitmap() } }.getOrNull()
            if (image == null) null else id to image
        }.toMap()
    }
    var doubleRocket by remember { mutableStateOf(false) }
    var dieValue by remember { mutableIntStateOf(0) }
    LaunchedEffect(animationEvent?.seqId) {
        if (animationEvent != null) {
            dieValue = animationEvent.dieValue ?: 0
            delay(1100)
            onAnimationFinished()
        }
    }
    val palette = listOf(Color(0xFF55A8E8),Color(0xFFE85EAE),Color(0xFFF2A52B),Color(0xFF67B84B),Color(0xFFE95E52))
    Row(Modifier.fillMaxSize().background(Color(0xFF202629)).padding(7.dp), horizontalArrangement=Arrangement.spacedBy(7.dp)) {
        Box(Modifier.weight(1f).fillMaxHeight()) {
            Canvas(Modifier.fillMaxSize()) {
                val l=12f; val t=12f; val r=size.width-12f; val b=size.height-12f
                drawRoundRect(Color(0xFF343A3B),size=size,cornerRadius=androidx.compose.ui.geometry.CornerRadius(25f))
                drawRoundRect(Color(0xFF171D20),topLeft=androidx.compose.ui.geometry.Offset(l,t),size=androidx.compose.ui.geometry.Size(r-l,b-t),cornerRadius=androidx.compose.ui.geometry.CornerRadius(22f))
                drawRoundRect(Color.White,topLeft=androidx.compose.ui.geometry.Offset(l+8,t+8),size=androidx.compose.ui.geometry.Size(r-l-16,b-t-16),cornerRadius=androidx.compose.ui.geometry.CornerRadius(20f),style=Stroke(4f))
                val cw=(r-l-24)/12f; val ch=(b-t-24)/4f
                val x0=l+12; val y0=t+12
                val centers=mutableListOf<androidx.compose.ui.geometry.Offset>()
                for(i in 0..11) centers.add(androidx.compose.ui.geometry.Offset(x0+cw*(i+0.5f),y0+ch*0.5f))
                for(i in 1..3) centers.add(androidx.compose.ui.geometry.Offset(x0+cw*11.5f,y0+ch*(i+0.5f)))
                for(i in 11 downTo 0) centers.add(androidx.compose.ui.geometry.Offset(x0+cw*(i+0.5f),y0+ch*3.5f))
                for(i in 3 downTo 0) centers.add(androidx.compose.ui.geometry.Offset(x0+cw*0.5f,y0+ch*(i+0.5f)))
                centers.take(31).forEachIndexed { index, p ->
                    val cellW=if(index==0) cw*1.8f else cw*0.92f
                    val cellH=ch*0.84f
                    val cellColor=if(index==0) palette[0] else if(index==30) palette[4] else palette[index%palette.size]
                    drawRoundRect(cellColor,topLeft=androidx.compose.ui.geometry.Offset(p.x-cellW/2,p.y-cellH/2),size=androidx.compose.ui.geometry.Size(cellW,cellH),cornerRadius=androidx.compose.ui.geometry.CornerRadius(2f))
                    drawRoundRect(Color(0xFF202629),topLeft=androidx.compose.ui.geometry.Offset(p.x-cellW/2,p.y-cellH/2),size=androidx.compose.ui.geometry.Size(cellW,cellH),cornerRadius=androidx.compose.ui.geometry.CornerRadius(2f),style=Stroke(2f))
                    if(index==0||index==30||index%5==0) drawContext.canvas.nativeCanvas.drawText(if(index==0)"START" else if(index==30)"FINISH" else index.toString(),p.x,p.y+cellH*0.12f,android.graphics.Paint().apply{this.color=android.graphics.Color.DKGRAY;textSize=cellH*0.34f;textAlign=android.graphics.Paint.Align.CENTER;isFakeBoldText=true})
                }
                val canvas=drawContext.canvas.nativeCanvas
                canvas.drawText("MILD MILE",size.width*.49f,size.height*.53f,android.graphics.Paint().apply{color=android.graphics.Color.WHITE;textSize=ch*0.9f;textAlign=android.graphics.Paint.Align.CENTER;isFakeBoldText=true})
                canvas.drawText("CORRIDA ${publicState.raceNumber}/${publicState.maxRaces}",size.width*.49f,size.height*.63f,android.graphics.Paint().apply{color=android.graphics.Color.LTGRAY;textSize=ch*0.24f;textAlign=android.graphics.Paint.Align.CENTER})
                publicState.players.filter{it.activeRunner!=null&&!it.eliminated}.forEach { p ->
                    val center=centers.getOrNull(p.position.coerceIn(0,30)) ?: return@forEach
                    val image=portraits[p.activeRunner!!.id]
                    val d=(ch*0.78f).roundToInt()
                    if(image!=null) drawImage(image,dstOffset=androidx.compose.ui.unit.IntOffset((center.x-d/2).roundToInt(),(center.y-d/2).roundToInt()),dstSize=androidx.compose.ui.unit.IntSize(d,d))
                    else drawCircle(Color.White,ch*.25f,center)
                    if(p.id==publicState.currentTurnPlayerId) drawCircle(Color(0xFFFFD54F),ch*0.47f,center,style=Stroke(3f))
                }
            }
            if(playerState.isMyTurn) {
                Card(Modifier.align(Alignment.Center).widthIn(max=245.dp),colors=CardDefaults.cardColors(containerColor=Color(0xEE172126)),border=androidx.compose.foundation.BorderStroke(2.dp,Color(0xFFFFD54F)),shape=RoundedCornerShape(14.dp)) {
                    Column(Modifier.padding(10.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(5.dp)) {
                        Text("SUA VEZ!",color=Color(0xFFFFD54F),fontWeight=FontWeight.Black)
                        when {
                            playerState.pendingRoll!=null -> {
                                Text("Resultado: ${playerState.pendingRoll}  •  ${playerState.rerollsLeft} rerrolagens",color=Color.White)
                                Button(onClick={onPromptChoice("ACCEPT_ROLL")},modifier=Modifier.fillMaxWidth()){Text("MANTER RESULTADO")}
                                if(playerState.rerollsLeft>0) OutlinedButton(onClick={onRollDice(true,playerState.pendingDoubleRocket,false)},modifier=Modifier.fillMaxWidth()){Text("RERROLAR")}
                            }
                            playerState.pendingPrompt!=null -> {
                                Text(playerState.pendingPrompt!!.title,color=Color.White,fontSize=12.sp)
                                playerState.pendingPrompt!!.choices.forEach{choice->Button(onClick={onPromptChoice(choice.id)},modifier=Modifier.fillMaxWidth()){Text(choice.label,fontSize=11.sp)}}
                            }
                            else -> {
                                if((playerState.effectiveRunnerId?:playerState.activeRunner?.id)=="rocket_scientist") Row(verticalAlignment=Alignment.CenterVertically){Checkbox(doubleRocket,{doubleRocket=it});Text("Dobrar movimento",color=Color.White,fontSize=11.sp)}
                                Button(onClick={onRollDice(false,doubleRocket,false);doubleRocket=false},modifier=Modifier.fillMaxWidth().height(46.dp),colors=ButtonDefaults.buttonColors(containerColor=Color(0xFFFFC928))){Text("🎲 ROLAR DADO",color=Color(0xFF202020),fontWeight=FontWeight.Black)}
                                if((playerState.effectiveRunnerId?:playerState.activeRunner?.id)=="legs") OutlinedButton(onClick={onRollDice(false,false,true)},modifier=Modifier.fillMaxWidth()){Text("TROTE • MOVER 5")}
                            }
                        }
                    }
                }
            } else if(dieValue>0) Surface(Modifier.align(Alignment.Center),color=Color.White,shape=RoundedCornerShape(12.dp)){Text("🎲 $dieValue",Modifier.padding(16.dp),color=Color.Black,fontSize=24.sp,fontWeight=FontWeight.Black)}
        }
        Card(Modifier.width(178.dp).fillMaxHeight(),colors=CardDefaults.cardColors(containerColor=Color(0xFF171D20)),shape=RoundedCornerShape(12.dp)) {
            Column(Modifier.fillMaxSize().padding(9.dp),verticalArrangement=Arrangement.spacedBy(5.dp)) {
                Text("MILD MILE",color=Color(0xFFFFD54F),fontWeight=FontWeight.Black,fontSize=14.sp)
                Text("Corrida ${publicState.raceNumber}/${publicState.maxRaces}",color=Color.LightGray,fontSize=10.sp)
                Divider(color=Color.DarkGray)
                Text("JOGADORES",color=Color(0xFF8ED7F5),fontWeight=FontWeight.Bold,fontSize=10.sp)
                publicState.players.forEach{p->Text(p.activeRunner?.name?:p.name,color=Color.White,fontSize=10.sp,maxLines=1);Text(if(p.eliminated)"Eliminado" else "Casa ${p.position} • ${p.points} pts",color=Color.LightGray,fontSize=9.sp)}
                Divider(color=Color.DarkGray)
                Text("EVENTOS",color=Color(0xFFFFD54F),fontWeight=FontWeight.Bold,fontSize=10.sp)
                publicState.logs.take(14).forEach{Text(it,color=Color(0xFFE2E2E2),fontSize=9.sp,lineHeight=10.sp,maxLines=3)}
            }
        }
    }
}
