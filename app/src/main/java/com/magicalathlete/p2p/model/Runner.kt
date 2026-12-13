package com.magicalathlete.p2p.model

import kotlinx.serialization.Serializable

@Serializable
data class Runner(
    val id: String,
    val name: String,
    val icon: String,
    val color: String,
    val powerTitle: String,
    val ability: String
)

object RunnersPool {
    val ALL: List<Runner> = listOf(
        Runner("alchemist", "Alchemist", "⚗️", "#c4b5fd", "TRANSMUTA E CORRE", "Quando eu rolar 1 ou 2 para o meu movimento principal, posso mover 4 em vez disso."),
        Runner("baba_yaga", "Baba Yaga", "🏚️", "#fdba74", "PERNAS PRA QUE TE QUERO", "Derrube qualquer corredor que parar na minha casa, ou quando eu parar na dele."),
        Runner("banana", "Banana", "🍌", "#facc15", "ESCORREGÃO", "Eu derrubo qualquer corredor que passar por mim."),
        Runner("blimp", "Blimp", "🎈", "#7dd3fc", "ESTRATOSFERA", "Quando eu começar meu turno antes da segunda curva da pista, ganho +3 no meu movimento principal. Na curva ou depois dela, recebo -1."),
        Runner("centaur", "Centaur", "🐴", "#fdba74", "COICE DE CASCO", "Quando eu passar por um corredor, ele move -2."),
        Runner("cheerleader", "Cheerleader", "📣", "#f48fb1", "VAI TIME!", "Antes do meu movimento principal, posso fazer o(s) corredor(es) em último lugar mover 2. Se eu fizer isso, eu movo 1."),
        Runner("coach", "Coach", "📋", "#86efac", "BOM ESFORÇO", "Todos na minha casa ganham +1 em seu movimento principal, incluindo eu."),
        Runner("copycat", "Copycat", "🪞", "#c4b5fd", "COPIA AÍ", "Eu tenho o poder do corredor atualmente na liderança. Se houver empate, eu escolho."),
        Runner("dicemonger", "Dicemonger", "🎲", "#7dd3fc", "JOGO DE DADOS", "Qualquer um pode rerrolar seu movimento principal uma vez por turno. Quando outro corredor faz isso, eu movo 1."),
        Runner("duelist", "Duelist", "⚔️", "#f48fb1", "DUELO!", "Sempre que um corredor dividir a minha casa, posso gritar DUELO! Rolamos nossos dados e quem tirar o maior número move 2. Eu venço empates."),
        Runner("egg", "Egg", "🥚", "#facc15", "MEXIDO", "Antes da minha corrida, compre 3 corredores novos do baralho e escolha um. Eu tenho os poderes dele."),
        Runner("flipflop", "Flip Flop", "🔄", "#c4b5fd", "TROCA-TROCA", "Posso pular a rolagem do meu movimento principal e trocar de casa com outro corredor em vez disso."),
        Runner("genius", "Genius", "🧠", "#7dd3fc", "MENTE BRILHANTE", "Posso prever qual número vou rolar para o meu movimento principal. Se eu acertar, jogo outro turno depois deste."),
        Runner("gunk", "Gunk", "🟢", "#86efac", "MELECA", "Outros corredores recebem -1 em seus movimentos principais."),
        Runner("hare", "Hare", "🐇", "#facc15", "SOBERBA", "Eu ganho +2 no meu movimento principal. Quando eu começar meu turno sozinho na liderança, eu pulo meu movimento."),
        Runner("heckler", "Heckler", "🗣️", "#fdba74", "ALEGRIA ALHEIA", "Quando um corredor terminar seu turno a até 1 casa de onde começou, eu movo 2."),
        Runner("huge_baby", "Huge Baby", "👶", "#f48fb1", "GIGANTE MESMO", "Ninguém nunca pode estar na minha casa, além do Start. Sempre que isso fosse acontecer, coloque o corredor na casa atrás de mim em vez disso."),
        Runner("hypnotist", "Hypnotist", "🌀", "#c4b5fd", "SSSSSS...", "Antes do meu movimento principal, posso teletransportar (warp) um corredor para a minha casa."),
        Runner("inchworm", "Inchworm", "🐛", "#86efac", "MINHOQUINHA", "Quando outro corredor rolar 1 para seu movimento principal, ele pula esse movimento e eu movo 1."),
        Runner("lackey", "Lackey", "🧢", "#7dd3fc", "SIM, SENHOR!", "Quando outro corredor rolar 6 para seu movimento principal, eu movo 2 antes que ele se mova."),
        Runner("leaptoad", "Leaptoad", "🐸", "#86efac", "PULA-SAPO", "Enquanto me movo, pulo casas com outros corredores nelas."),
        Runner("legs", "Legs", "🦵", "#fdba74", "TROTE", "Posso pular a rolagem do meu movimento principal e mover 5 em vez disso."),
        Runner("lovable_loser", "Lovable Loser", "🥺", "#fda4af", "Ô DÓ...", "Antes do meu movimento principal, ganho 1 ficha de ponto se eu estiver sozinho em último lugar."),
        Runner("magician", "Magician", "🎩", "#c4b5fd", "POOF!", "Posso rerrolar meu movimento principal até duas vezes."),
        Runner("mastermind", "Mastermind", "♟️", "#7dd3fc", "SABE-TUDO", "No início do meu primeiro turno, prevejo qual corredor vencerá a corrida. Se eu acertar, a corrida termina imediatamente e eu fico em 2º."),
        Runner("mouth", "M.O.U.T.H.", "👄", "#fda4af", "NHAC!", "Quando eu parar em uma casa com exatamente um outro corredor, ele é eliminado da corrida."),
        Runner("party_animal", "Party Animal", "🥳", "#facc15", "MAGNETISMO ANIMAL", "Antes do meu movimento principal, todos os corredores movem 1 casa na minha direção. Cada outro corredor na minha casa me dá +1 no movimento principal."),
        Runner("rocket_scientist", "Rocket Scientist", "🚀", "#fda4af", "CABUM!", "Quando eu rolar para o meu movimento principal, posso mover o dobro desse número. Se eu fizer isso, eu caio."),
        Runner("romantic", "Romantic", "🌹", "#f48fb1", "AH, O AMOR!", "Quando qualquer um parar em uma casa com exatamente um outro corredor, eu movo 2."),
        Runner("scoocher", "Scoocher", "🛴", "#86efac", "COM LICENÇA", "Quando o poder de outro corredor acontecer, eu movo 1."),
        Runner("sisyphus", "Sisyphus", "🪨", "#fdba74", "SEM PARAR", "Antes da minha corrida, pego 4 fichas de ponto. Quando eu rolar 6 para o meu movimento principal, em vez de mover, teletransporto para o Start e perco 1 ficha."),
        Runner("skipper", "Skipper", "⏭️", "#7dd3fc", "LOBO DO MAR", "Quando qualquer um rolar 1 para o movimento principal, eu sou o próximo na ordem de turno."),
        Runner("stickler", "Stickler", "📏", "#fdba74", "NA VERDADE...", "Outros corredores só podem cruzar a linha de chegada movendo a quantidade exata que precisam. Se passarem, não se movem."),
        Runner("suckerfish", "Suckerfish", "🐟", "#86efac", "CARONA!", "Quando um corredor na minha casa se mover, eu posso mover para a nova casa dele."),
        Runner("third_wheel", "Third Wheel", "🕯️", "#fda4af", "SEGURA VELA", "Antes do meu movimento principal, posso teletransportar (warp) para qualquer casa com exatamente 2 corredores nela."),
        Runner("twin", "Twin", "👯", "#c4b5fd", "DOSE DUPLA", "Antes da minha corrida, posso escolher um corredor que venceu uma corrida anterior e correr com os poderes dele.")
    )

    fun getById(id: String?): Runner? = ALL.find { it.id == id }
}
