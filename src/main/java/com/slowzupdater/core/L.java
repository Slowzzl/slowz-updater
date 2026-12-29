package com.slowzupdater.core;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** Texts of the helper window and the checker, in Portuguese or English (the game's language). */
public final class L {
    private static volatile boolean pt = true;
    private static final Map<String, String> PT = new HashMap<>(), EN = new HashMap<>();

    private L() {}

    public static void setLang(String lang) {
        pt = lang == null || lang.isBlank() || lang.toLowerCase(Locale.ROOT).startsWith("pt");
    }

    public static String lang() {
        return pt ? "pt_br" : "en_us";
    }

    public static String t(String key, Object... a) {
        String s = (pt ? PT : EN).getOrDefault(key, EN.getOrDefault(key, key));
        return a.length == 0 ? s : String.format(s, a);
    }

    private static void k(String key, String p, String e) {
        PT.put(key, p);
        EN.put(key, e);
    }

    static {
        k("st_hashing", "Lendo %d mods...", "Reading %d mods...");
        k("st_pack", "Conferindo o modpack (%s)...", "Checking the modpack (%s)...");
        k("st_github", "Conferindo o GitHub (%s)...", "Checking GitHub (%s)...");
        k("st_modrinth", "Conferindo o Modrinth...", "Checking Modrinth...");
        k("st_curseforge", "Conferindo o CurseForge...", "Checking CurseForge...");
        k("st_none", "Tudo atualizado.", "Everything is up to date.");
        k("st_found", "%d atualizações encontradas.", "%d updates found.");
        k("err_pack_empty", "arquivo vazio", "empty file");
        k("err_pack_format", "não é um modpack do Modrinth (.mrpack / modrinth.index.json) nem do CurseForge (manifest.json)",
                "not a Modrinth (.mrpack / modrinth.index.json) or CurseForge (manifest.json) modpack");
        k("err_cf_key", "modpack do CurseForge precisa da chave da API do CurseForge (Fontes)", "a CurseForge modpack needs a CurseForge API key (Sources)");
        k("err_hash", "o arquivo baixado de %s não confere (hash diferente)", "the file downloaded for %s does not match (wrong hash)");

        k("title", "SlowzUpdater", "SlowzUpdater");
        k("header", "<html><b>%d atualizações</b> antes de abrir o jogo. Marque o que quer atualizar:</html>",
                "<html><b>%d updates</b> before the game opens. Tick what you want to update:</html>");
        k("header_full", "<html><b>Reinstalar o modpack inteiro:</b> %d arquivos serão baixados de novo.</html>",
                "<html><b>Reinstall the whole modpack:</b> %d files will be downloaded again.</html>");
        k("col_name", "Mod", "Mod");
        k("col_old", "Agora", "Now");
        k("col_new", "Nova versão", "New version");
        k("col_src", "Fonte", "Source");
        k("col_size", "Tamanho", "Size");
        k("all", "Marcar tudo", "Tick all");
        k("none", "Desmarcar", "Untick all");
        k("ignore", "Ignorar marcados", "Ignore ticked");
        k("ignore_tip", "Essas versões não serão mais oferecidas", "These versions will not be offered again");
        k("reinstall", "Reinstalar o modpack inteiro", "Reinstall the whole modpack");
        k("reinstall_tip", "Baixa de novo todos os arquivos do modpack (e as configs dele), apagando os que ele não usa mais. Mods que você colocou por conta própria ficam.",
                "Downloads every modpack file again (and its configs), deleting the ones it no longer uses. Mods you added yourself stay.");
        k("skip", "Agora não", "Not now");
        k("skip_tip", "Abre o jogo sem atualizar. Dá para atualizar depois pelo botão no menu principal.", "Opens the game without updating. You can update later from the main menu button.");
        k("update", "Atualizar e abrir o jogo", "Update and open the game");
        k("dont_ask", "Não mostrar esta janela ao abrir (atualizo pelo menu do jogo)", "Do not show this window on launch (I update from the game menu)");
        k("open_page", "Abrir página", "Open page");
        k("manual", "baixar no site", "download on the site");
        k("new_file", "novo", "new");
        k("removed", "removido do modpack", "dropped by the modpack");
        k("remove_action", "apagar", "delete");
        k("same", "baixar de novo", "download again");
        k("live", "sem reiniciar", "no restart");
        k("beta", "beta", "beta");
        k("loading_full", "Lendo o modpack inteiro...", "Reading the whole modpack...");
        k("manual_note", "Os itens \"baixar no site\" vêm do CurseForge e o autor não permite download por outros programas: use Abrir página.",
                "\"download on the site\" items come from CurseForge and their author forbids downloads by other programs: use Open page.");

        k("prog_title", "SlowzUpdater: atualizando", "SlowzUpdater: updating");
        k("prog_wait", "Esperando o jogo fechar...", "Waiting for the game to close...");
        k("prog_dl", "Baixando %s (%d/%d)", "Downloading %s (%d/%d)");
        k("prog_apply", "Colocando os arquivos no lugar...", "Putting the files in place...");
        k("prog_relaunch", "Abrindo o jogo de novo...", "Opening the game again...");
        k("prog_done", "Pronto! %d atualizações aplicadas.", "Done! %d updates applied.");
        k("prog_errors", "Algumas atualizações falharam:", "Some updates failed:");
        k("prog_backup", "Os arquivos antigos estão guardados em slowzupdater/backup.", "The old files are kept in slowzupdater/backup.");
        k("prog_relaunch_fail", "Não consegui abrir o jogo sozinho: abra pelo launcher, já está atualizado.",
                "Could not open the game by itself: open it from the launcher, it is already updated.");
        k("prog_open_anyway", "Abrir o jogo", "Open the game");
        k("close", "Fechar", "Close");
        // server console
        k("c_head", "SlowzUpdater %s: procurando atualizações dos mods do servidor...", "SlowzUpdater %s: looking for updates of the server's mods...");
        k("c_none", "Tudo atualizado (%d mods conferidos).", "Everything up to date (%d mods checked).");
        k("c_found", "%d atualizações (%d mods conferidos):", "%d updates (%d mods checked):");
        k("c_new", "novo", "new");
        k("c_remove", "apagar (saiu do modpack)", "delete (dropped by the modpack)");
        k("c_manual", "baixar no site", "download on the site");
        k("err_no_packs", "Nenhum modpack nas fontes (config/slowzupdater.json, \"packs\").", "No modpack in the sources (config/slowzupdater.json, \"packs\").");
        k("c_help", """
                Comandos:
                  tudo            atualiza tudo que está marcado com *
                  1 3 5-8         atualiza só esses números
                  ignorar 4 6     esconde essas versões (não aparecem mais)
                  reinstalar      lista o modpack inteiro de novo (arquivos e configs)
                  lista           mostra a lista de novo
                  pular           abre o servidor sem atualizar (Enter vazio também)""", """
                Commands:
                  all             updates everything marked with *
                  1 3 5-8         updates only those numbers
                  ignore 4 6      hides those versions (they will not show again)
                  reinstall       lists the whole modpack again (files and configs)
                  list            shows the list again
                  skip            starts the server without updating (empty Enter too)""");
        k("c_wait", "Digite um comando e aperte Enter (sem resposta em %d s: %s).", "Type a command and press Enter (no answer in %d s: %s).");
        k("c_def_skip", "abre sem atualizar", "starts without updating");
        k("c_def_all", "atualiza tudo e abre", "updates everything and starts");
        k("c_timeout", "Ninguém respondeu: %s.", "Nobody answered: %s.");
        k("c_unknown", "Não entendi \"%s\". Digite ajuda.", "Did not understand \"%s\". Type help.");
        k("c_bad_num", "Número fora da lista: %s", "Number not on the list: %s");
        k("c_ignored", "Ignorado: %s", "Ignored: %s");
        k("c_apply", "Aplicando %d atualizações...", "Applying %d updates...");
        k("c_done", "Pronto: %d aplicadas. Os arquivos antigos estão em slowzupdater/backup.", "Done: %d applied. The old files are in slowzupdater/backup.");
        k("c_fail", "Falhou: %s", "Failed: %s");
        k("c_start", "Iniciando o servidor: %s", "Starting the server: %s");
        k("c_nojar", "Não achei o jar do servidor. Coloque o nome dele em config/slowzupdater.json (serverJar).",
                "Could not find the server jar. Put its name in config/slowzupdater.json (serverJar).");
        k("c_later", "Os arquivos entram quando o servidor desligar; no próximo início, já está atualizado.",
                "The files go in when the server shuts down; next start, it is up to date.");
        k("c_tip", "Dica: use o slowzupdater-server.jar como arquivo de início do servidor para atualizar antes de carregar, sem reiniciar.",
                "Tip: use slowzupdater-server.jar as the server's start file to update before loading, with no restart.");
        k("c_self", "O slowzupdater-server.jar também foi atualizado.", "slowzupdater-server.jar was updated too.");
        k("c_pending", "Aplicando atualizações que ficaram da última vez...", "Applying updates left from last time...");
        k("c_sync", "Lista de mods para os jogadores: %d mods (%d baixam do site, %d o servidor envia).",
                "Mod list for players: %d mods (%d download from the site, %d sent by the server).");
    }
}
