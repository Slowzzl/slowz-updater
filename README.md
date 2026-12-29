# SlowzUpdater

Atualiza mods e modpacks de Minecraft (Fabric 1.21.1) sem ninguém baixar arquivo na mão nem mexer na pasta `mods`.
Funciona no jogo e no servidor. *English below.*

## No jogo

- **Janela antes do jogo carregar**: nos primeiros segundos da abertura (antes do Minecraft pesado carregar), se houver
  algo novo, abre uma janela com a lista. Marque/desmarque cada mod, ignore versões, abra a página do mod, ou
  reinstale o modpack inteiro. "Atualizar e abrir o jogo" fecha na hora, troca os arquivos e abre o jogo de novo
  sozinho, sem passar pelo launcher. Para PC fraco, isso custa só alguns segundos, não um carregamento inteiro.
- **Painel no menu principal** (botão "Atualizações" no canto):
  - *Aplicar ao fechar o jogo*: baixa enquanto você joga e troca os arquivos quando você fecha. Não precisa reiniciar
    nada a mais. Resource packs e shaders entram na hora.
  - *Atualizar e reiniciar*: fecha, troca e reabre sozinho.
  - *Fontes...*: link do modpack, fonte padrão (Nenhuma / Modrinth / CurseForge), chave do CurseForge, repositórios do
    GitHub e *Fonte de cada mod...* (Modrinth, CurseForge, um GitHub, um link direto ou desligado, mod por mod).
- **Entrar num servidor com mods diferentes**: se o servidor também tem o SlowzUpdater, ao entrar aparece a lista do
  que falta ou está em outra versão. "Baixar e reiniciar" baixa tudo (do site do mod, ou do próprio servidor para
  mods que não estão em site nenhum), reinicia o jogo e **entra no servidor de novo sozinho**.

## No servidor (ex.: Enxada Host, qualquer painel Pterodactyl)

1. Coloque o `slowzupdater-<versão>.jar` em `mods/`.
2. Copie o mesmo arquivo para a pasta principal do servidor com o nome `slowzupdater-server.jar`.
3. No painel, troque o **arquivo do servidor** (jar de início) para `slowzupdater-server.jar`.

Ao ligar, o console mostra:

```
[SlowzUpdater] 3 atualizações (168 mods conferidos):
[SlowzUpdater] 1) * Catch Indicator          3.1.1 -> 3.2  (Modrinth)
[SlowzUpdater] 2) * Cloth Config v15         15.0.140 -> 15.0.166+fabric  (Modrinth)
[SlowzUpdater] 3) * Controlling              19.0.5 -> 19.0.7  (Modrinth)
[SlowzUpdater] Digite um comando e aperte Enter (sem resposta em 30 s: abre sem atualizar).
```

Comandos: `tudo`, `1 3 5-8`, `modpack`, `ignorar 4`, `reinstalar`, `lista`, `pular`, `parar` (não abre o servidor). Fontes também se escolhem ali: `modpack <link>`, `fontes`, `fonte 3 modrinth`, `fonte todos cf`, `chave <chave>`, `conferir`. Os arquivos são trocados **antes** de o
servidor carregar e ele inicia em seguida no mesmo Java: sem reinício e sem memória extra. Se ninguém responder, ele
segue sozinho (um reinício automático do painel nunca fica travado). O `slowzupdater-server.jar` se atualiza sozinho
junto com o mod.

Sem trocar o jar de início (só o mod em `mods/`), o console pergunta do mesmo jeito, mas os arquivos entram quando o
servidor desligar.

O servidor também monta a lista de mods para os jogadores (todos os mods de `mods/` que não são só de servidor; mods só
de cliente colocados ali também vão para os jogadores).

## Fontes

Nada é procurado nem baixado até a pessoa escolher de onde. Quem monta o modpack pode deixar isso pronto no
`config/slowzupdater.json` que vai junto.

| Fonte | Como |
|---|---|
| Modpack | `dono/repo` do GitHub (último release com `.mrpack`/`.zip`), página do modpack no Modrinth ou CurseForge, ou link direto de `.mrpack`, `modrinth.index.json`, `.zip` do CurseForge, `.zip` de uma pasta do jogo ou `manifest.json` |
| Modrinth | por mod ou como padrão: cada mod é reconhecido pelo arquivo |
| CurseForge | por mod ou como padrão; precisa de uma chave da API (console.curseforge.com). Alguns autores não permitem download por outros programas: esses aparecem como "baixar no site" |
| GitHub | por mod (`github:dono/repo`) ou na lista (`dono/repo [padrão]`): o release mais novo que tem o jar daquele mod, mesmo num repositório com vários mods |
| Link | por mod (`url:https://...`): atualiza quando o arquivo do link muda |

Antes do jogo abrir: **Atualizar e abrir**, **Abrir sem instalar** ou **Não abrir**.

## config/slowzupdater.json

| Campo | Padrão | O quê |
|---|---|---|
| `checkOnLaunch` | `true` | procura ao abrir o jogo |
| `askOnLaunch` | `true` | janela antes do jogo quando houver algo novo |
| `checkInGame` | `true` | procura em segundo plano (menu principal) |
| `launchTimeoutSeconds` | `8` | quanto a procura antes do jogo pode demorar; depois disso termina no menu |
| `defaultSource` | `""` | fonte dos mods sem fonte própria: `""` (nenhuma), `modrinth` ou `curseforge` |
| `modSources` | `{}` | fonte de cada mod (id do mod): `modrinth`, `curseforge`, `github:dono/repo[#padrão]`, `url:https://...` ou `off` |
| `curseforgeKey` / `github` / `packs` | | chave do CurseForge, repositórios do GitHub, links de modpack |
| `ignored` / `neverTouch` | | versões ignoradas / arquivos que nunca são mexidos |
| `language` | `""` | idioma do console do servidor (`pt_br` ou `en_us`) |
| `serverJar` | `""` | jar que o `slowzupdater-server.jar` inicia (vazio = acha sozinho) |
| `serverLaunch` | `same` | `same` = mesmo Java; `child` = um segundo Java (use se o servidor não abrir com `same`) |
| `serverWaitSeconds` | `120` | quanto o console espera a primeira resposta (0 = não pergunta); depois do primeiro comando não há mais limite |
| `serverDefault` | `skip` | sem resposta: `skip` (não atualiza) ou `all` (atualiza tudo) |
| `syncClients` | `true` | manda a lista de mods para quem entra |
| `serveFiles` | `true` | o servidor envia os mods que não estão em site nenhum |

Os arquivos antigos ficam em `slowzupdater/backup/` (as 3 últimas vezes).

---

## English

Updates Minecraft mods and modpacks (Fabric 1.21.1) with nobody downloading files by hand.

- **Before the game loads**: a window lists what is new. Tick each mod, ignore versions, or reinstall the whole
  modpack. "Update and open the game" swaps the files and reopens the game by itself, without the launcher.
- **Main menu panel**: apply when the game closes (download while playing), or update and restart now.
- **Joining a server with different mods** (the server runs SlowzUpdater too): download what is missing from the mod's
  site or from the server itself, restart, and rejoin automatically.
- **Server**: put the jar in `mods/` and a copy named `slowzupdater-server.jar` as the server's start jar. The console
  lists the updates; answer with `all`, `1 3 5-8`, `modpack`, `ignore 4`, `reinstall`, `list`, `skip` or `stop` (do not
  start the server). Sources are picked there too: `modpack <link>`, `sources`, `source 3 modrinth`, `source all cf`,
  `key <key>`, `check`. Files are swapped before
  the server loads and it starts in the same Java, with no restart. With no answer it goes on by itself.

Nothing is looked up until the player picks where from: a modpack link (GitHub `owner/repo`, a Modrinth or CurseForge
modpack page, or a direct `.mrpack` / `.zip` / `manifest.json`), a default source (Modrinth or CurseForge) and/or a
source per mod (Modrinth, CurseForge, a GitHub repo, a direct link, or off). Before the game opens: **Update and
launch**, **Launch without installing** or **Don't launch**. Settings in `config/slowzupdater.json` (see the table above).

License: MIT.
