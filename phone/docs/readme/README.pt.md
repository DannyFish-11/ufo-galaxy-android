<!-- translated-from: README.md @ 5295b43dceb0 -->
<div align="center">

<img src="../media/logo.png" alt="Mika" width="88" />

# Mika

**O assistente de IA que mora no seu celular: diga uma frase e ele resolve tudo em segundo plano.**

Ele usa apps, navega na web, executa código, cria imagens e vídeos, atende e faz ligações, e lê e grava os dados do seu celular. Ele trabalha numa tela oculta em segundo plano, então você continua usando o celular normalmente.

<a href="https://github.com/wangzan101/Mika/releases/latest"><picture><source media="(prefers-color-scheme: dark)" srcset="../media/readme/download.pt.dark.svg" /><img src="../media/readme/download.pt.light.svg" height="102" alt="Baixar APK" /></picture></a>&nbsp;<a href="https://github.com/wangzan101/Mika"><picture><source media="(prefers-color-scheme: dark)" srcset="../media/readme/star.pt.dark.svg" /><img src="../media/readme/star.pt.light.svg" height="102" alt="Star" /></picture></a>

<sub>Android 10+ · Código aberto e gratuito · Sem servidor · Sem root</sub><br/>
<sub><a href="#comece-em-três-passos">Começar ↓</a> · <a href="../README.en.md">Documentação</a></sub>

<a href="https://github.com/wangzan101/Mika"><img src="https://img.shields.io/github/stars/wangzan101/Mika?style=flat&logo=github&label=Star&color=FFD700" alt="Star" /></a> <a href="https://github.com/wangzan101/Mika/releases"><img src="https://img.shields.io/github/downloads/wangzan101/Mika/total?label=downloads&color=2ea043" alt="downloads" /></a> <a href="https://github.com/wangzan101/Mika/releases/latest"><img src="https://img.shields.io/github/v/release/wangzan101/Mika?include_prereleases&label=version" alt="versão" /></a> <a href="https://trendshift.io/repositories/326940#achievements"><img src="https://img.shields.io/badge/Trendshift-%231%20Kotlin%20daily%20%26%20weekly-555" alt="Trendshift: nº 1 em Kotlin do dia e da semana" /></a>

<img src="../media/readme/hero.webp" width="100%" alt="Animação de apresentação do Mika: começa com o logo do Mika e a frase &quot;O assistente de IA que mora no seu celular&quot;; depois você diz &quot;compare três casas de chá com leite aqui perto e monte uma tabela&quot; e continua rolando o celular enquanto o Mika abre um app de delivery na tela em segundo plano, compara as lojas uma por uma e entrega uma tabela; em seguida, três gravações de tela reais: comparar dois celulares na web em uma tabela, salvar no Dianping três cafés vistos no Xiaohongshu e fazer um gráfico de uma fatura; por fim, os oito tipos de coisas que ele sabe fazer" />

[English](../../README.md) · [简体中文](README.zh-CN.md) · [繁體中文](README.zh-Hant.md) · [日本語](README.ja.md) · [한국어](README.ko.md) · [Español](README.es.md) · [Türkçe](README.tr.md) · [Tiếng Việt](README.vi.md) · Português · [Русский](README.ru.md) · [Bahasa Indonesia](README.id.md) · [العربية](README.ar.md) · [فارسی](README.fa.md) · [ئۇيغۇرچە](README.ug.md) · [Uyghurche](README.ug-Latn.md)

<sub>Esta versão foi traduzida do README em inglês. Se algo soar estranho ou não bater com o original, PRs são bem-vindos.</sub>

</div>

<table>
<tr>
<td align="center" width="20%" valign="top">📱<br/><b>Não ocupa a sua tela</b><br/><sub>Trabalha numa tela separada em segundo plano enquanto você usa o celular</sub></td>
<td align="center" width="20%" valign="top">🧩<br/><b>Funciona com qualquer app</b><br/><sub>Lê a tela e encontra os botões como uma pessoa, sem integração específica para cada app</sub></td>
<td align="center" width="20%" valign="top">📲<br/><b>Instalou, usou</b><br/><sub>Um único APK: sem root, sem computador ligado o tempo todo</sub></td>
<td align="center" width="20%" valign="top">🔒<br/><b>Seus dados ficam no celular</b><br/><sub>Não existe servidor do Mika; ele só conversa com o modelo que você escolher</sub></td>
<td align="center" width="20%" valign="top">🧠<br/><b>Melhora com o uso</b><br/><sub>Lembra das suas preferências e transforma tarefas concluídas em habilidades</sub></td>
</tr>
</table>

## O que ele pode fazer por você

É só falar. Tudo abaixo é gravação de tela ou captura de tela real de um celular de teste.

<sub>Várias demonstrações usam apps populares na China: o WeChat é o principal app de mensagens de lá, o Meituan é para delivery de comida, e o Xiaohongshu (RED) e o Dianping servem para descobrir lugares para ir. O Mika não depende deles; funciona com qualquer app ou site no seu celular.</sub>

<table>
<tr>
<th colspan="2" align="center">📱 Use qualquer app</th>
<th align="center">🌐 Navegue na web</th>
</tr>
<tr>
<td align="center" valign="top" width="33%"><img src="../media/readme/app-capsule-order.webp" width="220" alt="Assistindo a um vídeo, toque na cápsula e diga &quot;peça no Meituan a mesma comida da última vez&quot;; o Mika abre o Meituan na pequena visualização ao vivo da cápsula, encontra aquele restaurante e para antes de finalizar a compra para esperar por você; o vídeo nunca pausa" /><br/><b>"Peça no Meituan a mesma comida da última vez"</b><br/><sub>Dito pela cápsula com o vídeo rodando; para antes de finalizar a compra para o seu OK</sub></td>
<td align="center" valign="top" width="33%"><img src="../media/readme/app-ask-screen-save.webp" width="220" alt="Olhando uma lista de cafés no Xiaohongshu, toque na cápsula, pergunte sobre esta tela e diga &quot;salve os três primeiros no Dianping&quot;; o Mika abre o Dianping em segundo plano e salva um por um" /><br/><b>"Salve os três primeiros no Dianping"</b><br/><sub>"Perguntar sobre esta tela" numa lista do Xiaohongshu; ele encontra e salva cada um</sub></td>
<td align="center" valign="top" width="33%"><img src="../media/readme/web-compare-phones.webp" width="220" alt="O navegador em segundo plano percorre páginas da web e uma tabela comparando dois celulares aparece no chat" /><br/><b>"Compare o iPhone 17 Pro e o Xiaomi 17 Pro numa tabela"</b><br/><sub>Lê sites oficiais e análises no navegador em segundo plano; com as fontes</sub></td>
</tr>
<tr>
<th colspan="2" align="center">🧮 Arquivos e cálculos</th>
<th align="center">🎨 Imagens e vídeos</th>
</tr>
<tr>
<td align="center" valign="top"><img src="../media/readme/files-bill-chart.webp" width="220" alt="Envie uma fatura e o Mika executa Python para desenhar um gráfico de gastos" /><br/><b>"Para onde foi meu dinheiro no mês passado? Faça um gráfico"</b><br/><sub>Executa Python no celular e responde com um gráfico e conclusões</sub></td>
<td align="center" valign="top"><img src="../media/readme/files-receipts-pdf.webp" width="220" alt="Escolhe na galeria as fotos de recibos deste mês e junta tudo em um PDF no chat" /><br/><b>"Junte as fotos de recibos deste mês em um PDF"</b><br/><sub>Escolhe os recibos na galeria e envia o PDF no chat</sub></td>
<td align="center" valign="top"><img src="../media/readme/gen-poster.webp" width="220" alt="Um pôster bege em estilo de convite para um clube do livro aparece no chat, com um PNG para celular e um PDF A4 para imprimir" /><br/><b>"Faça um pôster para o clube do livro deste fim de semana"</b><br/><sub>E ainda um PDF A4 pronto para imprimir</sub></td>
</tr>
<tr>
<th align="center">📞 Atenda e faça ligações</th>
<th align="center">🗂️ Dados do celular</th>
<th align="center">⏰ Automação</th>
</tr>
<tr>
<td align="center" valign="top"><img src="../media/readme/phone-auto-answer.webp" width="220" alt="A aba de atendimento das chamadas com IA: o atendimento automático está em espera, com configurações de quem atender, quanto tempo esperar, quem você sempre atende pessoalmente, a saudação e as instruções para a IA" /><br/><b>Atende ligações por você e liga para resolver coisas</b><br/><sub>Ao desligar, você recebe um resumo e as pendências</sub></td>
<td align="center" valign="top"><img src="../media/readme/data-app-usage.webp" width="220" alt="Perguntado quais apps foram mais usados nos últimos 7 dias, o Mika lê direto as estatísticas de uso do celular e monta o ranking em segundos" /><br/><b>"Quais apps eu mais usei nos últimos 7 dias?"</b><br/><sub>Sem abrir nenhum app, ranking em segundos</sub></td>
<td align="center" valign="top"><img src="../media/readme/auto-daily-issues.webp" width="220" alt="Diga &quot;todo dia às 8 da manhã, veja as issues novas de wangzan101/Mika no GitHub, separe os bugs e ordene por prioridade&quot;; o Mika combina as regras de ordenação e confirma uma tarefa agendada que roda todo dia às 08:00" /><br/><b>"Todo dia às 8, veja as issues novas e ordene os bugs"</b><br/><sub>Cria uma tarefa agendada que roda no horário</sub></td>
</tr>
</table>

Você também pode dizer:

- **Apps**: "Resuma o que o grupo conversou hoje"; defina o Mika como assistente digital padrão e mantenha o botão liga/desliga pressionado para chamá-lo com a tela atual <sub>(funciona com qualquer app, sem root e sem integração específica para cada app; logins, códigos de verificação e pagamentos ficam com você)</sub>
- **Web**: "Veja o que as pessoas dizem sobre estes fones e resuma prós e contras", "Baixe o PDF deste artigo e traduza para o português" <sub>(um navegador embutido de nível desktop que continua conectado, faz downloads e uploads)</sub>
- **Arquivos**: "Transcreva esta gravação e transforme em ata de reunião", "Junte as tabelas destas capturas de tela em uma planilha do Excel" <sub>(cada conversa tem uma sandbox Linux que executa Python, Node e shell)</sub>
- **Criar**: envie uma foto, "troque o fundo por uma praia"; "faça um vídeo de 5 segundos com esta foto" <sub>(imagens com OpenAI ou Gemini, vídeos com Volcengine Ark Seedance ou OpenAI, tudo com a sua própria chave)</sub>
- **Ligações**: "Ligue para o técnico e pergunte a que horas ele pode vir consertar o ar-condicionado amanhã"; depois da ligação, rascunhe uma mensagem de acompanhamento <sub>(modo Padrão: reconhecimento de voz → seu modelo de chat → síntese de voz, com qualquer modelo; ou Tempo real com OpenAI Realtime, Volcengine Ark Doubao ou Google Gemini Live)</sub>
- **Dados do celular**: "Passe a reunião de amanhã para as 4 e mande SMS para todos os convidados", "Qual era aquele código de verificação de agora há pouco?", "Ative o Não perturbe e desative amanhã às 7"
- **Automação**: "Faça meus check-ins diários nestes apps de compras, e daqui pra frente todo dia às 8", "Me avise quando isto baixar mais de R$ 250"
- **Miniapps**: "Faça um registro de quanta água eu bebo", "Quanta água eu bebi esta semana?" <sub>(pequenas ferramentas que o Mika cria no chat, cada uma com seus próprios dados e tela; tarefas agendadas e lembretes também podem registrar nelas)</sub>

## Chame de qualquer lugar

<table>
<tr>
<td align="center" width="26%"><img src="../media/readme/remote-wechat.webp" width="180" alt="No WeChat, mande para o Mika &quot;veja quantas estrelas wangzan101/Mika tem no GitHub e me mande uma captura de tela&quot;; o Mika verifica em segundo plano e devolve o texto e a captura no WeChat" /><br/><b>Na rua? Mande uma frase pelo WeChat</b><br/><sub>Os resultados voltam no WeChat; o Feishu também funciona</sub></td>
<td align="center" width="74%"><img src="../media/readme/remote-computer.webp" width="700" alt="À esquerda, o Claude no computador passa uma tarefa em uma frase; à direita, o Mika no celular abre um gráfico de vendas de SUVs na tela em segundo plano, e o resultado volta para o computador" /><br/><b>Agentes de IA no seu computador podem passar tarefas para ele</b><br/><sub>Uma frase no Claude Code ou no Codex e a tarefa é feita no celular (<a href="../computer.en.md">usar o Mika a partir do computador</a>)</sub></td>
</tr>
</table>

<table>
<tr>
<th colspan="2" align="center">🤖 Any AI product can call Mika</th>
</tr>
<tr>
<td align="center" valign="top" width="50%"><img src="../media/readme/remote-doubao.webp" width="360" alt="In Doubao, say &quot;use Mika MCP, open Settings and look up this phone's model&quot;; Mika opens Settings in the background and replies with the model, system, chip, memory and storage" /><br/><b>Doubao</b><br/><sub>"Open Settings and tell me this phone's model"</sub></td>
<td align="center" valign="top" width="50%"><img src="../media/readme/remote-workbuddy.webp" width="360" alt="In WorkBuddy, say &quot;use Mika MCP to open Xiaohongshu and see what's there&quot;; Mika opens the app and lists the posts on the feed" /><br/><b>WorkBuddy</b><br/><sub>"Open Xiaohongshu and see what's there"</sub></td>
</tr>
<tr>
<td align="center" valign="top" width="50%"><img src="../media/readme/remote-today.webp" width="180" alt="In Today, say &quot;open the first three jobs and just say hi&quot;; Mika opens each job on the app, greets the recruiter and moves on, then reports all three as delivered" /><br/><b>Today</b><br/><sub>"Open the first three jobs and say hi"</sub></td>
<td align="center" valign="top" width="50%"><img src="../media/readme/remote-manus.webp" width="180" alt="In Manus, ask to send a message to a test group; Mika opens WeChat, finds the group, sends the message and confirms it appeared" /><br/><b>Manus</b><br/><sub>"Send a message to the test group on WeChat"</sub></td>
</tr>
</table>

| De onde | Como |
|---|---|
| **Cápsula flutuante** | Em qualquer app, toque na cápsula e escolha **Perguntar sobre esta tela** para mandar o que você está vendo: "como devo responder?", "salve estes lugares"; também dá para digitar ou falar |
| **Segurar o botão liga/desliga** | Com o Mika como assistente digital padrão, mantenha pressionado para chamá-lo já com a tela atual anexada |
| **Ligações** | Atende e faz ligações por você, depois escreve um resumo e mensagens de acompanhamento |

## Comece em três passos

1. **Instale**: baixe o APK em [Releases](https://github.com/wangzan101/Mika/releases/latest).
2. **Conecte um modelo**: em Configurações › Modelo, informe uma chave de API, ou simplesmente entre com uma conta do ChatGPT, xAI ou OpenRouter ([modelos e login](../models.en.md)). Os modelos são cobrados pelos preços do provedor; o Mika em si é gratuito.
3. **Para usar os apps do celular**: siga o assistente "Configurar o controle do celular" em Configurações e pareie a depuração sem fio no celular uma única vez ([guia de configuração](../setup-guide.en.md)). Pule esta etapa se você só quer chat, web e arquivos.

Depois, experimente dizer: "Coloque alarmes para 9:40 e 10:00 amanhã de manhã".

> 💡 Tem um computador por perto? Mande isto para o agente de IA dele, e ele configura tudo para você:<br/>
> `Siga https://github.com/wangzan101/Mika/blob/main/docs/install-with-agent.en.md para instalar o Mika no celular Android conectado por USB.`

## E tem mais

<table>
<tr>
<td align="center" width="25%"><img src="../media/readme/skip-splash-ad.webp" width="150" alt="Um anúncio de abertura é pulado automaticamente" /><br/><sub>Anúncios de abertura, pulados num piscar de olhos</sub></td>
<td align="center" width="25%"><img src="../media/readme/ask-screen-reply.webp" width="150" alt="Chega uma mensagem de texto; toque na cápsula e pergunte sobre esta tela, &quot;como devo responder?&quot;, e o Mika sugere respostas para algumas situações" /><br/><sub>Perguntar sobre esta tela: "como devo responder?"</sub></td>
<td align="center" width="25%"><img src="../media/readme/teach-skill.webp" width="150" alt="Ensinando o Mika a consultar um ranking de vendas de SUVs num app de carros; depois de uma demonstração, ele transforma os passos em uma habilidade" /><br/><sub>Mostre uma vez e ele aprende</sub></td>
<td align="center" width="25%"><img src="../media/readme/memory-preference.webp" width="150" alt="Diga &quot;daqui pra frente, meu café sempre com menos gelo&quot; e uma nova preferência aparece na página de memória" /><br/><sub>Diga uma vez, lembrado para sempre</sub></td>
</tr>
</table>

- **Converse enquanto ele trabalha**: acrescente, corrija ou interrompa a qualquer momento durante uma tarefa; depois de parar, diga "continue" e ele retoma de onde parou.
- **Tarefas salvas e de várias etapas**: salve o que você diz com frequência como modelos com lacunas; encadeie várias etapas e ele faz tudo em ordem.
- **Segure para falar**: o reconhecimento de voz do próprio celular, mais de uma dúzia de provedores de voz ou um pacote de voz offline.
- **Extensões**: servidores MCP (Notion, GitHub e outros, com configuração guiada) e plugins; um bot do Feishu ([Feishu](../feishu.en.md)).
- **Veja cada passo**: reveja o que ele tocou e digitou em cada etapa; uso de tokens por dia e por provedor.

Por padrão o Mika fica no **modo autônomo** e faz tudo sozinho; desative-o em Configurações › Controle do celular e ele consulta você antes de pagar, ligar ou desinstalar e redefinir apps ([o que o Mika pergunta antes](../modes.en.md)). Para os detalhes de cada recurso, veja [recursos em detalhe](../features.en.md).

<details>
<summary>Apps e sites com conhecimento de uso embutido (o que não está na lista também funciona)</summary>

A lista completa está na seção [And more](../../README.md#and-more) do README em inglês e se atualiza automaticamente sempre que o conhecimento embutido muda.

</details>

<details>
<summary>Provedores de modelo suportados</summary>

A lista completa de provedores predefinidos, e os tipos de API a que a opção "Personalizado" se conecta, está na seção [And more](../../README.md#and-more) do README em inglês e se atualiza automaticamente a partir do código.

Você também pode dispensar a chave e entrar com uma conta do ChatGPT (Plus / Pro), xAI / Grok ou OpenRouter. Os passos para adicionar um modelo, e o que saber sobre cada tipo de login, estão em [modelos e login](../models.en.md).

</details>

## Quais celulares

Chat, web e arquivos funcionam a partir do Android 10; usar apps exige Android 12, e o **Android 14+ é recomendado**. Não sabe se o seu celular dá conta? Rode Configurações › Controle do celular › **Autoverificação de compatibilidade**: leva cerca de um minuto, e você pode [nos enviar os resultados](https://github.com/wangzan101/Mika/issues/new?template=device-report.yml) com um toque.

<details>
<summary>Requisitos detalhados</summary>

| | Requisito |
|---|---|
| Chat, web, arquivos | Android 10 ou mais recente |
| Usar apps do celular | Android 12 ou mais recente; **Android 14+ recomendado** (a tela em segundo plano tem o próprio foco, então não atrapalha o que você digita na tela principal, e tarefas de conversas diferentes podem rodar ao mesmo tempo) |
| Sandbox Linux | Dispositivos arm64 |
| Chamadas com IA | Depende do áudio de chamada do celular; em alguns poucos modelos, o outro lado não ouve a IA |

</details>

## Privacidade e segurança

- **Não existe servidor do Mika**: o que você diz e o que está na sua tela vão apenas para o provedor de modelo que você configurou; chaves de API ficam guardadas com criptografia no celular; memórias, conversas e registros de execução ficam no aparelho (o backup e a transferência do Android os levam para um celular novo, sem as chaves), e a verificação de atualizações só fala com o GitHub (e com os espelhos de atualização listados em Sobre; ligados por padrão, você pode editá-los ou desligá-los).
- A memória guarda apenas preferências e jeitos de fazer as coisas que você deixou claros, e você pode ver, editar ou apagar tudo; senhas, códigos e números de cartão só são guardados quando você pede para lembrar.
- Operar apps e sites de terceiros automaticamente pode violar os termos de serviço deles, então use o bom senso. Para qualquer coisa importante, confira os resultados ([aviso legal](../disclaimer.en.md)). Apps como o WeChat têm seus próprios controles de risco e podem mostrar um alerta de segurança ou restringir o login quando operados automaticamente: mantenha um ritmo moderado e tenha cuidado com contas importantes.

<details>
<summary><b>Perguntas frequentes</b></summary>

**A depuração sem fio desligou sozinha?** O Android desliga quando você troca de Wi-Fi ou reinicia o celular. Com a sua permissão, o Mika liga de novo sozinho; se mesmo assim não conectar, volte a "Configurar o controle do celular" e pareie novamente.

**Não acha a depuração sem fio no celular?** Alguns sistemas de celular não têm essa opção. Você pode iniciar o assistente do celular a partir de um computador via USB; veja o [guia de configuração](../setup-guide.en.md).

**Algumas telas não podem ser lidas ou capturadas?** Páginas como as de pagamento e de digitação de senha bloqueiam capturas de tela, então ali o Mika pede para você assumir.

**Posso usar um modelo rodando no meu próprio computador?** Sim: escolha "Personalizado" como provedor e informe o endereço dele na sua rede local.

**O app está em português?** Sim. A interface vem em português, inglês, árabe, persa, chinês simplificado, chinês tradicional, japonês, coreano, espanhol, russo, indonésio, turco e vietnamita, acompanha o idioma do sistema e pode ser trocada em Configurações › Idioma e aparência. O conhecimento embutido sobre apps e sites está escrito em chinês, mas isso não limita você: o modelo entende tudo, e você pode falar com o Mika em português.

**De onde vêm as atualizações?** Apenas das [Releases](https://github.com/wangzan101/Mika/releases) deste repositório; você também pode atualizar pelo app em Sobre o Mika › Verificar atualizações.

Mais respostas no [FAQ](../faq.en.md).

</details>

## Como funciona

O assistente do celular é iniciado pela depuração sem fio (pareamento uma única vez) e abre os apps numa tela virtual separada; o Mika lê a estrutura da interface, olha uma captura de tela quando isso não basta e decide onde tocar em seguida. O projeto completo está nas [notas de arquitetura](../dev/architecture.md).

<details>
<summary>Diagrama</summary>

```mermaid
flowchart LR
    you["O que você diz"] --> mika["Mika<br/>(no seu celular)"]
    mika <--> model["Provedor de modelo que você escolher"]
    mika --> screen["Tela em segundo plano<br/>assistente do celular + acessibilidade"] --> apps["Apps no celular"]
    mika --> web["Navegador embutido"] --> sites["Sites"]
    mika --> data["Dados do celular<br/>SMS, agenda, contatos…"]
    mika --> box["Sandbox Linux"]
    mika --> call["Ligações<br/>voz em tempo real"]
```
</details>

## Comunidade e contribuição

- **Documentação**: todos os documentos e uma ordem de leitura sugerida estão no [índice da documentação](../README.en.md)
- **Comunidade**: entre no [chat em grupo no X](https://x.com/i/chat/group_join/g2116926829198246025/48B52j5svL); para falar com o autor pelo WeChat, escaneie o QR code no app em Sobre o Mika › Falar com o autor (mencione o Mika no pedido)
- **Siga o autor**: X [@wangzan101](https://x.com/wangzan101)
- **Relate um problema**: [abra uma issue](https://github.com/wangzan101/Mika/issues/new/choose); no app, Sobre o Mika › Enviar feedback pode anexar diagnósticos
- **Contribua**: o jeito mais fácil de começar é adicionar conhecimento de uso para um app ou site (texto simples, sem código); contribuições de código também são bem-vindas, veja o [guia de contribuição](../../.github/CONTRIBUTING.md)

<p align="center"><a href="https://github.com/wangzan101/Mika"><picture><source media="(prefers-color-scheme: dark)" srcset="../media/readme/star-card.pt.dark.svg" /><img src="../media/readme/star-card.pt.light.svg" width="640" alt="Se o Mika economiza seu tempo, dê uma estrela — isso ajuda mais gente a encontrá-lo." /></picture></a></p>

## Star History

<a href="https://star-history.com/#wangzan101/Mika&Date">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="https://api.star-history.com/svg?repos=wangzan101/Mika&type=Date&theme=dark&v=20261125-2135" />
    <img alt="Star History Chart" src="https://api.star-history.com/svg?repos=wangzan101/Mika&type=Date&v=20261125-2135" width="600" />
  </picture>
</a>

## Colaboradores

Obrigado a todos que ajudaram a construir o Mika:

<a href="https://github.com/wangzan101/Mika/graphs/contributors">
  <img src="https://contrib.rocks/image?repo=wangzan101/Mika&max=100&columns=12" alt="Colaboradores" />
</a>

## Licença

[Apache-2.0](../../LICENSE) · [NOTICE](../../NOTICE) · [Componentes de terceiros](../../licenses/THIRD_PARTY_NOTICES.md)
