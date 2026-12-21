package com.atlassolucoes.sentinela

import com.atlassolucoes.sentinela.logica.*
import org.junit.Assert.*
import org.junit.Test

/* Telefones SÓ falsos. Textos de notificação de exemplo: os que o Daniel viu no LibreLinkUp (25/11). */
class LogicaTest {
    private val LIBRE = "com.freestylelibre.app.br"

    private val configJson = """
        {"familia":{"versao":3,"doc":{
          "acompanhada":{"apelido":"Estrela","emoji":"⭐"},
          "familia":[
            {"id":"pai","apelido":"Pai","emoji":"👨","telefone":"+5511900000000","anota":true},
            {"id":"mae","apelido":"Mãe","emoji":"👩","telefone":"+5511900000001","anota":true},
            {"id":"p-dinda","apelido":"Dinda","emoji":"👩","telefone":"+5511900000002","anota":false},
            {"id":"filha","apelido":"Filha","emoji":"👧","telefone":"","anota":true},
            {"id":"p-ruim","apelido":"X","telefone":"123","anota":false}],
          "mensagens":{"recebem":{"pai":{"alertas":true,"vida":true},"mae":{"alertas":true,"vida":false},
             "p-dinda":{"alertas":true,"vida":false},"p-ruim":{"alertas":true,"vida":true}},
             "vidaHoras":2,"conteudo":{"valor":true,"seta":true,"hora":true,"apelido":false}}}}}
    """.trimIndent()

    @Test fun reconheceAlarmesDaAbbott() {
        assertEquals(TipoAviso.ALARME_ALTA, Reconhecedor.reconhecer(LIBRE, "Helena", "Alarme de glicose alta: 222 mg/dL →", false).tipo)
        assertEquals(TipoAviso.ALARME_BAIXA, Reconhecedor.reconhecer(LIBRE, null, "Alarme de glicose baixa: 57 mg/dL ↓", false).tipo)
        assertEquals(TipoAviso.PERDA_SINAL, Reconhecedor.reconhecer(LIBRE, "Helena", "Nenhum dado recente. Você não está mais recebendo dados.", false).tipo)
        assertEquals(TipoAviso.PERDA_SINAL, Reconhecedor.reconhecer(LIBRE, "Alarme de perda de sinal", "", false).tipo)
        val r = Reconhecedor.reconhecer(LIBRE, "Helena", "Alarme de glicose alta: 222 mg/dL →", false)
        assertEquals(222, r.leitura.valor); assertEquals("estavel", r.leitura.seta); assertTrue(r.ehAlarme)
    }

    @Test fun leituraComumNaoEhAlarme() {
        val r = Reconhecedor.reconhecer(LIBRE, "Helena", "Leitura de glicose: 57 mg/dL ↓", true)
        assertEquals(TipoAviso.LEITURA, r.tipo); assertEquals(57, r.leitura.valor); assertEquals("descendo", r.leitura.seta); assertFalse(r.ehAlarme)
    }

    @Test fun outrosAppsEFixaSemNumeroSaoIgnorados_desconhecidaDaAbbottViraAviso() {
        assertEquals(TipoAviso.IGNORAR, Reconhecedor.reconhecer("com.whatsapp", "Alarme", "glicose alta 300 mg/dL", false).tipo)
        assertEquals(TipoAviso.IGNORAR, Reconhecedor.reconhecer(LIBRE, "FreeStyle LibreLink", "Em execução", true).tipo)
        assertEquals(TipoAviso.AVISO_ABBOTT, Reconhecedor.reconhecer(LIBRE, "Sensor", "Seu sensor termina em 1 dia", false).tipo)
        assertFalse("'falta' não é 'alta'", Reconhecedor.reconhecer(LIBRE, null, "Alarme: leitura em falta", false).tipo == TipoAviso.ALARME_ALTA)
    }

    @Test fun configLidaSoComTelefonesValidos() {
        val c = LeitorConfig.ler(configJson)!!
        assertEquals(3, c.versao); assertEquals(2, c.vidaHoras)
        assertEquals(listOf("+5511900000000", "+5511900000001", "+5511900000002"), c.telefonesAlerta())
        assertEquals(listOf("+5511900000000"), c.telefonesVida())
        assertNull(LeitorConfig.ler("{\"familia\":null}"))
        assertNull(LeitorConfig.ler("lixo"))
    }

    @Test fun mensagemDeAlarme_semTextoDaAbbott_semNome_ascii_umSms() {
        val c = LeitorConfig.ler(configJson)!!
        val r = Reconhecedor.reconhecer(LIBRE, "Helena Gomes De Carvalho", "Alarme de glicose alta: 222 mg/dL →", false)
        val m = Mensagens.alarme(c, r, "03:20")
        assertEquals("Atlas Saude: ALARME glicose alta (app Abbott). 222 mg/dL estavel as 03:20", m)
        assertFalse(m.contains("Helena")); assertTrue(m.length <= 160); assertTrue(m.all { it.code in 0x20..0x7E })
        val comApelido = c.copy(conteudo = c.conteudo.copy(apelido = true, seta = false))
        assertEquals("Atlas Saude: Estrela - ALARME glicose alta (app Abbott). 222 mg/dL as 03:20", Mensagens.alarme(comApelido, r, "03:20"))
    }

    @Test fun mensagemDeVida() {
        val c = LeitorConfig.ler(configJson)!!
        assertEquals("Atlas Saude: Sentinela funcionando (14:30). Ultima leitura: 120 mg/dL estavel as 14:25.",
            Mensagens.vida(c, "14:30", Leitura(120, "estavel"), "14:25", 5))
        assertEquals("Atlas Saude: Sentinela funcionando (14:30). Sem leitura recente do sensor.", Mensagens.vida(c, "14:30", Leitura(120, "estavel"), "13:00", 90))
        assertEquals("Atlas Saude: Sentinela funcionando (14:30). Sem leitura recente do sensor.", Mensagens.vida(c, "14:30", null, null, null))
    }

    @Test fun freios() {
        val dia = "2026-11-25"; var e = EstadoFreios(); val t0 = 1_000_000_000L
        var r = Freios.alarme(e, TipoAviso.ALARME_ALTA, t0, dia, 3); assertEquals(Decisao.ENVIAR, r.first); e = r.second
        r = Freios.alarme(e, TipoAviso.ALARME_ALTA, t0 + 5 * 60_000, dia, 3); assertEquals("mesmo tipo em 10 min", Decisao.REPETIDO, r.first)
        r = Freios.alarme(e, TipoAviso.AVISO_ABBOTT, t0 + 5 * 60_000, dia, 3); assertEquals("outro tipo passa", Decisao.ENVIAR, r.first); e = r.second
        // enche a hora com eventos não críticos (alta e aviso), alternando para não cair no "repetido"
        listOf(11, 16, 22, 27).forEachIndexed { i, m -> r = Freios.alarme(e, if (i % 2 == 0) TipoAviso.ALARME_ALTA else TipoAviso.AVISO_ABBOTT, t0 + m * 60_000L, dia, 3); e = r.second }
        r = Freios.alarme(e, TipoAviso.ALARME_ALTA, t0 + 40 * 60_000, dia, 3); assertEquals("7º evento não crítico na hora", Decisao.LIMITE_HORA, r.first)
        assertEquals("baixa nunca é barrada", Decisao.ENVIAR, Freios.alarme(e, TipoAviso.ALARME_BAIXA, t0 + 40 * 60_000, dia, 3).first)
        var cheio = EstadoFreios(dia = dia, smsHoje = Freios.SMS_POR_DIA - 1)
        r = Freios.alarme(cheio, TipoAviso.ALARME_ALTA, t0, dia, 3); assertEquals(Decisao.AVISAR_TETO, r.first); cheio = r.second
        r = Freios.alarme(cheio, TipoAviso.ALARME_ALTA, t0 + 3 * 60 * 60_000L, dia, 3); assertEquals(Decisao.LIMITE_DIA, r.first)
        r = Freios.alarme(cheio, TipoAviso.ALARME_ALTA, t0 + 3 * 60 * 60_000L, "2026-11-26", 3); assertEquals("dia novo zera o teto", Decisao.ENVIAR, r.first)
        assertEquals(e, Freios.deJson(Freios.paraJson(e)))
    }

    @Test fun altaProlongadaNuncaCalaBaixaNemPerdaDeSinal() {
        val dia = "2026-11-25"; var e = EstadoFreios(); val t0 = 2_000_000_000L
        // alta repetida a cada 11 min por 10 h: esgota o limite por hora e o teto do dia
        var t = t0
        repeat(60) { e = Freios.alarme(e, TipoAviso.ALARME_ALTA, t, dia, 4).second; t += 11 * 60_000L }
        assertNotEquals(Decisao.ENVIAR, Freios.alarme(e, TipoAviso.ALARME_ALTA, t, dia, 4).first)
        assertEquals("baixa passa", Decisao.ENVIAR, Freios.alarme(e, TipoAviso.ALARME_BAIXA, t, dia, 4).first)
        assertEquals("perda de sinal passa", Decisao.ENVIAR, Freios.alarme(e, TipoAviso.PERDA_SINAL, t, dia, 4).first)
        assertEquals("alarme genérico passa", Decisao.ENVIAR, Freios.alarme(e, TipoAviso.ALARME, t, dia, 4).first)
        val depois = Freios.alarme(e, TipoAviso.ALARME_BAIXA, t, dia, 4).second
        assertEquals("baixa ainda não repete em 10 min", Decisao.REPETIDO, Freios.alarme(depois, TipoAviso.ALARME_BAIXA, t + 60_000, dia, 4).first)
    }

    @Test fun listaDeQuemRecebeMudou() {
        val c = LeitorConfig.ler(configJson)!!
        assertFalse(LeitorConfig.mudouQuemRecebe(null, c))
        assertFalse(LeitorConfig.mudouQuemRecebe(c, c.copy(versao = 4)))
        assertTrue(LeitorConfig.mudouQuemRecebe(c, c.copy(alertas = setOf("pai"))))
    }

    @Test fun vidaNaHora() {
        assertFalse(Vida.estaNaHora(0, 0, 10 * Freios.HORA_MS))
        assertTrue(Vida.estaNaHora(2, 0, 2 * Freios.HORA_MS))
        assertFalse(Vida.estaNaHora(2, 0, Freios.HORA_MS))
    }

    @Test fun assistenteMostraOPrimeiroPassoQueFalta() {
        val tudo = Situacao(true, true, true, true, true, true)
        assertEquals(Etapa.PRONTO, Etapas.proxima(tudo))
        assertEquals(Etapa.BOAS_VINDAS, Etapas.proxima(tudo.copy(comecou = false)))
        assertEquals(Etapa.NOTIFICACOES, Etapas.proxima(tudo.copy(notificacoes = false, sms = false)))
        assertEquals(Etapa.SMS, Etapas.proxima(tudo.copy(sms = false, bateria = false)))
        assertEquals(Etapa.BATERIA, Etapas.proxima(tudo.copy(bateria = false)))
        assertEquals(Etapa.FAMILIA, Etapas.proxima(tudo.copy(naFamilia = false, testou = false)))
        assertEquals(Etapa.TESTE, Etapas.proxima(tudo.copy(testou = false)))
        // perdeu o acesso depois de pronto: volta para o passo
        assertEquals(Etapa.NOTIFICACOES, Etapas.proxima(tudo.copy(notificacoes = false)))
        assertEquals(1, Etapas.numero(Etapa.NOTIFICACOES)); assertEquals(5, Etapas.numero(Etapa.TESTE)); assertEquals(0, Etapas.numero(Etapa.PRONTO))
    }

    @Test fun conviteLimpoEFormatado() {
        assertEquals("ABCD2345", Etapas.limparConvite(" abcd-2345 "))
        assertEquals("ABCD-2345", Etapas.mostrarConvite("abcd2345xyz"))
        assertEquals("AB", Etapas.mostrarConvite("a-b"))
    }

    @Test fun ponteSoParaONossoSite() {
        assertTrue(PonteRegras.origemPermitida("https://atlas-solucoes.github.io/diario-saude/"))
        assertTrue(PonteRegras.origemPermitida("https://atlas-solucoes.github.io/diario-saude/#/ajustes/vigia"))
        assertFalse(PonteRegras.origemPermitida("https://atlas-solucoes.github.io/outro-site/"))
        assertFalse(PonteRegras.origemPermitida("https://atlas-solucoes.github.io/diario-saude-falso/"))
        assertFalse(PonteRegras.origemPermitida("http://atlas-solucoes.github.io/diario-saude/"))
        assertFalse(PonteRegras.origemPermitida("https://atlas-solucoes.github.io/diario-saude/../outro/"))
        assertFalse(PonteRegras.origemPermitida("https://atlas-solucoes.github.io.mal.com/diario-saude/"))
        assertFalse(PonteRegras.origemPermitida(null))
    }

    @Test fun atualizacaoNaoDesligaOVigia() {
        assertTrue(PonteRegras.vigiaAtivo(null, temTokenAntigo = true))   // veio da v7 configurada
        assertFalse(PonteRegras.vigiaAtivo(null, temTokenAntigo = false)) // instalação nova: pergunta antes
        assertFalse(PonteRegras.vigiaAtivo(false, temTokenAntigo = true)) // desligado de propósito
        assertTrue(PonteRegras.vigiaAtivo(true, temTokenAntigo = false))
    }

    @Test fun tokenENomeDeArquivo() {
        assertTrue(PonteRegras.tokenValido("abcDEF0123456789_-x"))
        assertFalse(PonteRegras.tokenValido("curto"))
        assertFalse(PonteRegras.tokenValido("tem espaco no meio 12345"))
        assertEquals("relatorio-2026.pdf", PonteRegras.nomeArquivo("relatorio-2026.pdf"))
        assertEquals("a-b-c.pdf", PonteRegras.nomeArquivo("../a/b c.pdf").trimStart('-'))
        assertEquals("atlas-saude", PonteRegras.nomeArquivo(""))
    }

    @Test fun emergenciaTextoETrava() {
        for (t in listOf(Mensagens.emergencia("14:32"), Mensagens.estouBem("14:50"))) {
            assertTrue(t, t.length <= 160)
            assertTrue(t, t.all { it.code in 32..126 })
        }
        assertEquals("Atlas Saude: EMERGENCIA as 14:32. Ela apertou \"Nao estou bem\": precisa de ajuda, venha ate ela. Ligue agora.", Mensagens.emergencia("14:32"))
        assertTrue(Emergencia.podePedir(0L, 5L))
        assertFalse(Emergencia.podePedir(1000L, 61_000L))
        assertTrue(Emergencia.podePedir(1000L, 121_000L))
    }

    @Test fun localizacaoDoPedido() {
        assertTrue(Emergencia.localValido("-27.59487,-48.54822"))
        for (r in listOf("91.0,0.0", "1,2", "-27.5,-48.5;x", "javascript:1", "", "1.0,200.0")) assertFalse(r, Emergencia.localValido(r))
        val t = Mensagens.local("14:33", "-27.59487,-48.54822", 2500)
        assertTrue(t, t.length <= 160 && t.all { it.code in 32..126 })
        assertEquals("Atlas Saude: onde ela estava as 14:33 (~20 m): https://maps.google.com/?q=-27.59487,-48.54822",
            Mensagens.local("14:33", "-27.59487,-48.54822", 20))
        assertTrue(Emergencia.podeMandarLocal(1000L, 0L, 61_000L))
        assertFalse("sem pedido", Emergencia.podeMandarLocal(0L, 0L, 5L))
        assertFalse("depois de 10 min", Emergencia.podeMandarLocal(1000L, 0L, 1000L + 600_001L))
        assertFalse("uma vez por pedido", Emergencia.podeMandarLocal(1000L, 2000L, 3000L))
    }
}
