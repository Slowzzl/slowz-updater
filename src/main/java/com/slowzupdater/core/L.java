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
        k("err_cf_key", "o CurseForge precisa da chave da API do CurseForge (Fontes)", "CurseForge needs a CurseForge API key (Sources)");
        k("err_pack_none", "nenhum arquivo de modpack encontrado em %s", "no modpack file found in %s");
        k("err_pack_manual", "o autor não deixa programas baixarem esse modpack: baixe em %s", "the author does not let programs download this modpack: get it at %s");
        k("st_unconfigured", "Escolha de onde atualizar (Fontes): nada é baixado sem você escolher.", "Choose where to update from (Sources): nothing is downloaded until you choose.");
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
        k("c_self_later", "A versão nova do SlowzUpdater entra no lugar do jar de início quando o servidor desligar.", "The new SlowzUpdater replaces the start jar when the server shuts down.");
        k("c_mode_pack", "Modo: modpack inteiro (.mrpack/.zip). \"modo mods\" troca para só mods individuais (.jar de cada release).", "Mode: whole modpack (.mrpack/.zip). \"mode mods\" switches to individual mods only (each release's .jar).");
        k("c_mode_mods", "Modo: só mods individuais (.jar de cada release; os novos vêm sem * , escolha pelos números). \"modo pack\" volta ao modpack inteiro.", "Mode: individual mods only (each release's .jar; new ones come without *, pick them by number). \"mode pack\" goes back to the whole modpack.");
        k("w_tutorial", "Tutorial", "Tutorial");
        k("w_mode", "Modpack:", "Modpack:");
        k("w_mode_pack", "Inteiro (.mrpack / .zip)", "Whole (.mrpack / .zip)");
        k("w_mode_mods", "Só mods individuais (.jar)", "Individual mods only (.jar)");
        k("w_mode_tip", "Inteiro: baixa o modpack todo (mods, configs, mods novos e removidos). Só mods individuais: lê cada release do GitHub e pega só os .jar; os mods que você tem são atualizados e os outros aparecem desmarcados para você escolher. Bem mais rápido.",
                "Whole: the whole modpack (mods, configs, new and removed mods). Individual mods only: each GitHub release, its .jar files only; your mods are updated and the others show unticked for you to choose. Much faster.");
        k("w_tutorial_text", "<b>Como usar o SlowzUpdater</b><br><br>"
                + "<b>1. De onde atualizar.</b> Cole o link do modpack (GitHub dono/repo, página do Modrinth ou CurseForge) e clique em <i>+ Modpack</i>. Para um repositório com mods soltos, use <i>+ GitHub</i>. Também dá para escolher Modrinth ou CurseForge como fonte padrão, ou a fonte de cada mod em <i>Fonte de cada mod...</i>. Depois clique em <i>Procurar</i>.<br><br>"
                + "<b>2. Modpack inteiro ou só mods.</b> <i>Inteiro</i> baixa o modpack completo (.mrpack/.zip) com configs e mods novos. <i>Só mods individuais</i> pega apenas os .jar de cada release: mais rápido, e você marca quais mods novos quer.<br><br>"
                + "<b>3. A lista.</b> Marque o que quer atualizar. <i>Ignorar</i> esconde uma atualização; <i>Abrir página</i> mostra o mod no site.<br><br>"
                + "<b>4. Os botões.</b> <i>Atualizar e abrir</i> fecha o jogo, troca os arquivos e abre o Minecraft de novo. <i>Abrir sem instalar</i> segue sem mudar nada. <i>Não abrir</i> cancela a partida.<br><br>"
                + "Os arquivos trocados ficam guardados em <i>slowzupdater/backup</i>.",
                "<b>How to use SlowzUpdater</b><br><br>"
                + "<b>1. Where to update from.</b> Paste the modpack link (GitHub owner/repo, Modrinth or CurseForge page) and click <i>+ Modpack</i>. For a repository of loose mods use <i>+ GitHub</i>. You can also pick Modrinth or CurseForge as the default source, or each mod's source in <i>Each mod's source...</i>. Then click <i>Look up</i>.<br><br>"
                + "<b>2. Whole modpack or mods only.</b> <i>Whole</i> downloads the full modpack (.mrpack/.zip) with configs and new mods. <i>Individual mods only</i> takes just each release's .jar files: faster, and you tick the new mods you want.<br><br>"
                + "<b>3. The list.</b> Tick what to update. <i>Ignore</i> hides an update; <i>Open page</i> shows the mod's site.<br><br>"
                + "<b>4. The buttons.</b> <i>Update and launch</i> closes the game, swaps the files and opens Minecraft again. <i>Launch without installing</i> goes on unchanged. <i>Don't launch</i> cancels.<br><br>"
                + "Replaced files are kept in <i>slowzupdater/backup</i>.");
        k("w_tutorial_windows", "<b>Windows: o launcher abre de novo?</b> Para trocar os mods o jogo precisa fechar (o Windows trava os arquivos enquanto ele roda). Ao ver o jogo fechar, o launcher (oficial, TLauncher etc.) se reabre sozinho, se estiver configurado assim; o SlowzUpdater abre só o Minecraft. Para o launcher não aparecer, nas configurações dele escolha <i>Fechar o launcher quando o jogo iniciar</i> (no oficial: Configurações &gt; Geral &gt; \"Quando o jogo iniciar\").",
                "<b>Windows: the launcher opens again?</b> To swap mods the game has to close (Windows locks the files while it runs). When it sees the game close, the launcher (official, TLauncher...) reopens itself if set to; SlowzUpdater opens only Minecraft. To keep the launcher away, set it to <i>Close the launcher when the game starts</i> (official: Settings &gt; General &gt; \"When game starts\").");
        k("skip", "Abrir sem instalar", "Launch without installing");
        k("skip_tip", "Abre o jogo sem atualizar. Dá para atualizar depois pelo botão no menu principal.", "Opens the game without updating. You can update later from the main menu button.");
        k("update", "Atualizar e abrir", "Update and launch");
        k("w_sources", "De onde atualizar", "Where to update from");
        k("w_link", "Link:", "Link:");
        k("w_link_tip", "<html>Modpack: GitHub (dono/repo), página do Modrinth ou CurseForge, ou link de .mrpack / .zip / manifest.json</html>",
                "<html>Modpack: GitHub (owner/repo), a Modrinth or CurseForge page, or a .mrpack / .zip / manifest.json link</html>");
        k("w_add_pack", "+ Modpack", "+ Modpack");
        k("w_add_github", "+ GitHub", "+ GitHub");
        k("w_add_github_tip", "Repositório do GitHub com jars de mods: dono/repo [arquivo-*.jar]", "GitHub repository with mod jars: owner/repo [file-*.jar]");
        k("w_default", "Fonte padrão dos mods:", "Default mod source:");
        k("w_default_tip", "Para os mods sem fonte própria. Nenhuma = esses mods não são procurados.", "For mods without their own source. None = those mods are not looked up.");
        k("w_none", "Nenhuma", "None");
        k("w_cf_key", "Chave do CurseForge:", "CurseForge key:");
        k("w_cf_key_tip", "Opcional, de console.curseforge.com", "Optional, from console.curseforge.com");
        k("w_per_mod", "Fonte de cada mod...", "Each mod's source...");
        k("w_per_mod_tip", "Escolha mod por mod: Modrinth, CurseForge, GitHub, link ou desligado", "Pick mod by mod: Modrinth, CurseForge, GitHub, link or off");
        k("w_per_mod_help", "Clique na coluna Fonte para escolher. Para GitHub digite github:dono/repo (ou só dono/repo); para um link, url:https://... A coluna Existe em mostra onde esse arquivo foi encontrado.",
                "Click the Source column to pick. For GitHub type github:owner/repo (or just owner/repo); for a link, url:https://... The Found on column shows where that file was found.");
        k("w_find", "Procurar", "Look up");
        k("w_own", "%d mods com fonte própria", "%d mods with their own source");
        k("w_no_sources", "Nenhuma fonte ainda: cole o link do modpack acima, ou escolha uma fonte para os mods.", "No source yet: paste the modpack link above, or pick a source for the mods.");
        k("w_bad", "Use dono/repo do GitHub ou um link https://", "Use a GitHub owner/repo or an https:// link");
        k("w_checking", "Conferindo onde cada mod existe...", "Checking where each mod exists...");
        k("w_follow", "padrão", "default");
        k("w_off", "desligado", "off");
        k("w_found_on", "Existe em", "Found on");
        k("w_source", "Fonte", "Source");
        k("w_all_mr", "Modrinth onde existe", "Modrinth where found");
        k("w_all_cf", "CurseForge onde existe", "CurseForge where found");
        k("w_up_to_date", "<html><b>Tudo atualizado.</b> Dá para adicionar ou trocar fontes abaixo.</html>", "<html><b>Everything is up to date.</b> You can add or change sources below.</html>");
        k("w_unconfigured", "<html><b>Escolha de onde atualizar.</b> Nada é baixado sem você escolher.</html>", "<html><b>Choose where to update from.</b> Nothing is downloaded until you choose.</html>");
        k("dont_launch", "Não abrir", "Don't launch");
        k("dont_launch_tip", "Fecha sem atualizar e sem abrir o jogo.", "Closes without updating and without opening the game.");
        k("pack_line", "Modpack %s: %s → %s (%d arquivos)", "Modpack %s: %s → %s (%d files)");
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
        k("c_remove_side", "apagar (mod só de cliente, quebra o servidor)", "delete (client-only mod, breaks the server)");
        k("c_next", "Os mods novos já estão na pasta e passam a valer quando o servidor reiniciar. Dica: use o slowzupdater-server.jar como arquivo de início para valerem já neste início.",
                "The new mods are in the folder and take effect when the server restarts. Tip: use slowzupdater-server.jar as the start file so they take effect on this start.");
        k("err_gh_limit", "o GitHub limita 60 consultas por hora sem login: tente de novo daqui a pouco", "GitHub allows 60 lookups an hour without login: try again in a while");
        k("c_manual", "baixar no site", "download on the site");
        k("err_no_packs", "Nenhum modpack nas fontes (config/slowzupdater.json, \"packs\").", "No modpack in the sources (config/slowzupdater.json, \"packs\").");
        k("c_help", """
                Comandos:
                  tudo              atualiza tudo que está marcado com * e abre o servidor
                  1 3 5-8           atualiza só esses números
                  modpack           atualiza só o modpack
                  pular             abre o servidor sem instalar (Enter vazio também)
                  esperar           desliga a contagem (qualquer comando também desliga)
                  parar             não abre o servidor
                  ignorar 4 6       esconde essas versões (não aparecem mais)
                  reinstalar        lista o modpack inteiro de novo (arquivos e configs)
                  lista             mostra a lista de novo
                Fontes (de onde atualizar, nada é baixado sem você escolher):
                  modpack <link>    adiciona um modpack: GitHub (dono/repo), página do Modrinth ou CurseForge, ou link de .mrpack/.zip/manifest
                  modpacks          lista os modpacks; remover modpack 2 tira um
                  modo mods         só mods individuais (.jar de cada release); modo pack volta ao modpack inteiro
                  fontes            lista os mods e de onde cada um atualiza
                  fonte 3 modrinth  escolhe a fonte de um mod (modrinth, curseforge, github:dono/repo, url:link, nenhuma); 2-5 vale para vários
                  fonte todos cf    fonte padrão dos mods sem fonte própria (modrinth, curseforge ou nenhuma)
                  chave <chave>     chave da API do CurseForge (console.curseforge.com)
                  conferir          procura de novo""", """
                Commands:
                  all               updates everything marked with * and starts the server
                  1 3 5-8           updates only those numbers
                  modpack           updates only the modpack
                  skip              starts the server without installing (empty Enter too)
                  wait              turns the countdown off (any command does too)
                  stop              does not start the server
                  ignore 4 6        hides those versions (they will not show again)
                  reinstall         lists the whole modpack again (files and configs)
                  list              shows the list again
                Sources (where to update from; nothing is downloaded until you choose):
                  modpack <link>    adds a modpack: GitHub (owner/repo), a Modrinth or CurseForge page, or a .mrpack/.zip/manifest link
                  modpacks          lists the modpacks; remove modpack 2 takes one out
                  mode mods         individual mods only (each release's .jar); mode pack back to the whole modpack
                  sources           lists the mods and where each one updates from
                  source 3 modrinth picks a mod's source (modrinth, curseforge, github:owner/repo, url:link, none); 2-5 for several
                  source all cf     default source for mods without their own (modrinth, curseforge or none)
                  key <key>         CurseForge API key (console.curseforge.com)
                  check             looks again""");
        k("c_setup", "Nenhuma fonte escolhida ainda: nada foi procurado. Use modpack <link>, fontes / fonte, e depois conferir.",
                "No source chosen yet: nothing was looked up. Use modpack <link>, sources / source, then check.");
        k("c_wait_free", "Digite um comando e aperte Enter (sem limite de tempo; Enter vazio abre sem atualizar).", "Type a command and press Enter (no time limit; empty Enter starts without updating).");
        k("c_timer_off", "Contagem desligada: espero o tempo que precisar.", "Countdown off: I will wait as long as needed.");
        k("c_looking", "Procurando...", "Looking...");
        k("c_stopped", "Parado: o servidor não vai abrir.", "Stopped: the server will not start.");
        k("c_no_pack", "Nenhum modpack nas fontes. Adicione com: modpack <link>", "No modpack in the sources. Add one with: modpack <link>");
        k("c_pack_same", "O modpack já está na versão mais nova.", "The modpack is already on its newest version.");
        k("c_pack_added", "Modpack adicionado: %s (digite conferir)", "Modpack added: %s (type check)");
        k("c_pack_removed", "Modpack removido: %s", "Modpack removed: %s");
        k("c_key_set", "Chave do CurseForge salva.", "CurseForge key saved.");
        k("c_key_cleared", "Chave do CurseForge apagada.", "CurseForge key cleared.");
        k("c_discover", "Conferindo onde cada mod existe...", "Checking where each mod exists...");
        k("c_pack_line", "Modpack %s: %s -> %s (%d arquivos mudam). Digite modpack para atualizar só ele.", "Modpack %s: %s -> %s (%d files change). Type modpack to update only it.");
        k("c_pack_ok", "Modpack %s: %s, já é a versão mais nova.", "Modpack %s: %s, already the newest version.");
        k("c_src", "fonte", "source");
        k("c_src_none", "nenhuma", "none");
        k("c_found_on", "existe em:", "found on:");
        k("c_src_help", "Use: fonte <número|2-5|todos> <modrinth|curseforge|github:dono/repo|url:link|nenhuma>", "Use: source <number|2-5|all> <modrinth|curseforge|github:owner/repo|url:link|none>");
        k("c_src_all_only", "Para todos só dá modrinth, curseforge ou nenhuma.", "For all, only modrinth, curseforge or none.");
        k("c_src_all", "Fonte padrão dos mods: %s (digite conferir)", "Default mod source: %s (type check)");
        k("c_src_list_first", "Digite fontes primeiro para ver os números.", "Type sources first to see the numbers.");
        k("c_src_set", "%s: fonte %s", "%s: source %s");
        k("c_wait", "Digite um comando e aperte Enter. Enter vazio = abre o servidor agora, sem esperar (sem resposta em %d s: %s).", "Type a command and press Enter. Empty Enter = start the server now, no waiting (no answer in %d s: %s).");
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
