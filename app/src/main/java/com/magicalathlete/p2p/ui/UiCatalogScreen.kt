package com.magicalathlete.p2p.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Galeria de desenvolvimento para visualizar componentes reais do jogo.
 *
 * Os cards reutilizam RunnerCardItem, o mesmo Composable usado nas telas
 * de Draft e Escalação. Esta tela não é adicionada à navegação de produção.
 */
@Composable
fun UiCatalogScreen(
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MagicalPalette.Ink)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            MagicalText(
                text = "MAGICAL ATHLETE",
                color = MagicalPalette.Yellow,
                fontSize = 12.sp,
                fontWeight = FontWeight.Black
            )
            MagicalText(
                text = "UI COMPONENT CATALOG",
                color = Color.White,
                fontSize = 22.sp,
                fontWeight = FontWeight.Black
            )
            Text(
                text = "Galeria de desenvolvimento. Os exemplos usam dados fictícios.",
                color = Color(0xFFB8BBC7),
                fontSize = 12.sp
            )
        }

        CatalogSection(
            title = "CARTAS DE CORREDORES",
            description = "Componente real RunnerCardItem, reutilizado nas telas de Draft e Escalação."
        ) {
            LazyRow(
                contentPadding = PaddingValues(vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items(PreviewDataFactory.runners, key = { it.id }) { runner ->
                    RunnerCardItem(
                        runner = runner,
                        actionLabel = "EXEMPLO",
                        enabled = false,
                        onClick = {},
                        modifier = Modifier.width(170.dp)
                    )
                }
            }
        }

        CatalogSection(
            title = "BOTÕES E ESTADOS",
            description = "Referências de aparência para ações primárias, secundárias e indisponíveis."
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = {},
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MagicalPalette.Yellow,
                        contentColor = MagicalPalette.Ink
                    ),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("AÇÃO PRINCIPAL", fontWeight = FontWeight.Bold, fontSize = 10.sp)
                }
                OutlinedButton(
                    onClick = {},
                    modifier = Modifier.weight(1f)
                ) {
                    Text("SECUNDÁRIA", fontWeight = FontWeight.Bold, fontSize = 10.sp)
                }
            }
            Button(
                onClick = {},
                enabled = false,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("AÇÃO INDISPONÍVEL", fontWeight = FontWeight.Bold, fontSize = 10.sp)
            }
        }

        CatalogSection(
            title = "PAINÉIS E TIPOGRAFIA",
            description = "Elementos de referência usando a paleta e o texto padrão do jogo."
        ) {
            Surface(
                color = MagicalPalette.Panel,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    MagicalText(
                        text = "SUA VEZ!",
                        color = MagicalPalette.Yellow,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Black
                    )
                    Text(
                        text = "Escolha um corredor para sua equipe.",
                        color = Color(0xFFE2E8F0),
                        fontSize = 13.sp
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CatalogStateTag("PRONTO", Color(0xFF14532D))
                        CatalogStateTag("AGUARDANDO", Color(0xFF854D0E))
                        CatalogStateTag("BLOQUEADO", Color(0xFF7F1D1D))
                    }
                }
            }
        }

        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun CatalogSection(
    title: String,
    description: String,
    content: @Composable () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        MagicalText(
            text = title,
            color = MagicalPalette.Blue,
            fontSize = 13.sp,
            fontWeight = FontWeight.Black
        )
        Text(
            text = description,
            color = Color(0xFF9CA3AF),
            fontSize = 11.sp
        )
        content()
    }
}

@Composable
private fun CatalogStateTag(
    label: String,
    color: Color
) {
    Surface(
        color = color,
        shape = RoundedCornerShape(50)
    ) {
        Text(
            text = label,
            color = Color.White,
            fontWeight = FontWeight.Bold,
            fontSize = 9.sp,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
        )
    }
}

@Preview(
    name = "Magical Athlete - UI Component Catalog",
    showBackground = true,
    widthDp = 430,
    heightDp = 1000
)
@Composable
private fun UiCatalogScreenPreview() {
    MagicalAthleteP2PTheme {
        UiCatalogScreen()
    }
}
