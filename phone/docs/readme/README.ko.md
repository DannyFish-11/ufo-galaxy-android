<!-- translated-from: README.md @ cace81bcd7c3 -->

<div align="center">

<img src="../media/logo.png" alt="Mika" width="88" />

# Mika

**휴대폰 속에 사는 AI 비서: 한마디만 하면 백그라운드에서 일을 끝내 줍니다.**

앱 조작, 웹 검색, 코드 실행, 이미지와 동영상 생성, 전화 받기와 걸기, 휴대폰 데이터 읽고 쓰기까지 해냅니다. 보이지 않는 백그라운드 화면에서 일하기 때문에, 그동안에도 휴대폰은 평소처럼 쓰면 됩니다.

<a href="https://github.com/wangzan101/Mika/releases/latest"><picture><source media="(prefers-color-scheme: dark)" srcset="../media/readme/download.ko.dark.svg" /><img src="../media/readme/download.ko.light.svg" height="102" alt="APK 다운로드" /></picture></a>&nbsp;<a href="https://github.com/wangzan101/Mika"><picture><source media="(prefers-color-scheme: dark)" srcset="../media/readme/star.ko.dark.svg" /><img src="../media/readme/star.ko.light.svg" height="102" alt="Star" /></picture></a>

<sub>Android 10+ · 오픈 소스, 무료 · 서버 없음 · 루팅 불필요</sub><br/>
<sub><a href="#3단계로-시작하기">시작하기 ↓</a> · <a href="../README.en.md">문서</a></sub>

<a href="https://github.com/wangzan101/Mika"><img src="https://img.shields.io/github/stars/wangzan101/Mika?style=flat&logo=github&label=Star&color=FFD700" alt="Star" /></a> <a href="https://github.com/wangzan101/Mika/releases"><img src="https://img.shields.io/github/downloads/wangzan101/Mika/total?label=%EB%8B%A4%EC%9A%B4%EB%A1%9C%EB%93%9C&color=2ea043" alt="다운로드" /></a> <a href="https://github.com/wangzan101/Mika/releases/latest"><img src="https://img.shields.io/github/v/release/wangzan101/Mika?include_prereleases&label=%EB%B2%84%EC%A0%84" alt="버전" /></a> <a href="https://trendshift.io/repositories/326940#achievements"><img src="https://img.shields.io/badge/Trendshift-Kotlin%20%EC%9D%BC%EA%B0%84%C2%B7%EC%A3%BC%EA%B0%84%201%EC%9C%84-555" alt="Trendshift" /></a>

<img src="../media/readme/hero.webp" width="100%" alt="Mika 소개 애니메이션: 먼저 Mika 아이콘과 &quot;휴대폰 속 AI 비서&quot;가 나오고, 이어서 &quot;근처 밀크티 가게 세 곳 비교해서 표로 만들어 줘&quot;라고 말하면, 내가 휴대폰을 계속 보는 동안 Mika가 백그라운드 화면에서 배달 앱을 열어 가게를 하나씩 비교하고 표를 돌려줍니다. 이어서 실제 화면 녹화 세 편: 웹에서 휴대폰 두 대를 비교해 표로 만들기, 샤오훙수에서 본 카페 세 곳을 다중뎬핑에 저장하기, 청구서로 차트 그리기. 마지막으로 할 수 있는 여덟 가지 일" />

[English](../../README.md) · [简体中文](README.zh-CN.md) · [繁體中文](README.zh-Hant.md) · [日本語](README.ja.md) · 한국어 · [Español](README.es.md) · [Türkçe](README.tr.md) · [Tiếng Việt](README.vi.md) · [Português](README.pt.md) · [Русский](README.ru.md) · [Bahasa Indonesia](README.id.md) · [العربية](README.ar.md) · [فارسی](README.fa.md) · [ئۇيغۇرچە](README.ug.md) · [Uyghurche](README.ug-Latn.md)

<sub>이 한국어판은 영어판 README를 번역한 것입니다. 어색한 표현이나 원문과 다른 부분이 보이면 PR로 고쳐 주세요.</sub>

</div>

<table>
<tr>
<td align="center" width="20%" valign="top">📱<br/><b>내 화면을 차지하지 않음</b><br/><sub>내가 휴대폰을 쓰는 동안 별도의 백그라운드 화면에서 일합니다</sub></td>
<td align="center" width="20%" valign="top">🧩<br/><b>어떤 앱이든 OK</b><br/><sub>사람처럼 화면을 읽고 버튼을 찾아서, 앱별 연동이 필요 없습니다</sub></td>
<td align="center" width="20%" valign="top">📲<br/><b>설치하면 바로 사용</b><br/><sub>APK 하나면 끝: 루팅도, 컴퓨터 상시 연결도 필요 없습니다</sub></td>
<td align="center" width="20%" valign="top">🔒<br/><b>데이터는 내 휴대폰에만</b><br/><sub>Mika 서버는 없고, 내가 고른 모델하고만 통신합니다</sub></td>
<td align="center" width="20%" valign="top">🧠<br/><b>쓸수록 똑똑해짐</b><br/><sub>취향을 기억하고, 끝낸 일은 스킬로 만들어 둡니다</sub></td>
</tr>
</table>

## 대신 해 줄 수 있는 일

말만 하면 됩니다. 아래는 모두 테스트 휴대폰에서 찍은 실제 화면 녹화와 스크린샷입니다.

<sub>몇몇 데모에는 중국에서 많이 쓰는 앱이 나옵니다: WeChat은 중국의 대표 메신저, 메이퇀(Meituan)은 배달 앱, 샤오훙수(RED)와 다중뎬핑(Dianping)은 갈 곳을 찾는 앱입니다. Mika는 이 앱들 전용이 아니라 휴대폰에 있는 어떤 앱이나 사이트에서도 동작합니다.</sub>

<table>
<tr>
<th colspan="2" align="center">📱 어떤 앱이든 조작</th>
<th align="center">🌐 웹 검색</th>
</tr>
<tr>
<td align="center" valign="top" width="33%"><img src="../media/readme/app-capsule-order.webp" width="220" alt="동영상을 보다가 캡슐을 탭하고 &quot;메이퇀에서 지난번 그 가게 배달 똑같이 시켜 줘&quot;라고 말하면, Mika가 캡슐의 작은 실시간 화면에서 메이퇀을 열어 그 가게를 찾고 결제 직전에 멈춰 기다립니다. 동영상은 한 번도 멈추지 않습니다" /><br/><b>"메이퇀에서 지난번 그 가게 배달 똑같이 시켜 줘"</b><br/><sub>동영상을 보면서 캡슐로 말하면 결제 직전에 멈춰 확인을 기다립니다</sub></td>
<td align="center" valign="top" width="33%"><img src="../media/readme/app-ask-screen-save.webp" width="220" alt="샤오훙수에서 카페 목록을 보다가 캡슐을 탭해 이 화면에 대해 묻고 &quot;위의 세 곳 다중뎬핑에 저장해 줘&quot;라고 말하면, Mika가 백그라운드에서 다중뎬핑을 열어 하나씩 저장합니다" /><br/><b>"위의 세 곳 다중뎬핑에 저장해 줘"</b><br/><sub>샤오훙수 목록에서 '이 화면에 대해 묻기', 한 곳씩 찾아 저장</sub></td>
<td align="center" valign="top" width="33%"><img src="../media/readme/web-compare-phones.webp" width="220" alt="백그라운드 브라우저가 웹페이지를 훑고, 채팅에 휴대폰 두 대의 비교표가 나타납니다" /><br/><b>"iPhone 17 Pro와 Xiaomi 17 Pro를 표로 비교해 줘"</b><br/><sub>백그라운드 브라우저로 공식 사이트와 리뷰를 읽고 출처까지 첨부</sub></td>
</tr>
<tr>
<th colspan="2" align="center">🧮 파일과 계산</th>
<th align="center">🎨 이미지와 동영상</th>
</tr>
<tr>
<td align="center" valign="top"><img src="../media/readme/files-bill-chart.webp" width="220" alt="청구서를 보내면 Mika가 Python을 실행해 지출 차트를 그립니다" /><br/><b>"지난달에 돈을 어디에 썼는지 차트로 그려 줘"</b><br/><sub>휴대폰에서 Python을 실행해 차트와 요점을 답해 줍니다</sub></td>
<td align="center" valign="top"><img src="../media/readme/files-receipts-pdf.webp" width="220" alt="갤러리에서 이번 달 영수증 사진을 골라 PDF 하나로 묶어 채팅에 보냅니다" /><br/><b>"이번 달 영수증 사진을 PDF 하나로 묶어 줘"</b><br/><sub>갤러리에서 영수증을 골라 PDF로 채팅에 보내 줍니다</sub></td>
<td align="center" valign="top"><img src="../media/readme/gen-poster.webp" width="220" alt="베이지색 초대장 스타일의 독서 모임 포스터가 채팅에 나타나고, 휴대폰용 PNG와 인쇄용 A4 PDF가 함께 옵니다" /><br/><b>"이번 주말 독서 모임 포스터 만들어 줘"</b><br/><sub>바로 인쇄할 수 있는 A4 PDF도 함께</sub></td>
</tr>
<tr>
<th align="center">📞 전화 받기와 걸기</th>
<th align="center">🗂️ 휴대폰 데이터</th>
<th align="center">⏰ 자동화</th>
</tr>
<tr>
<td align="center" valign="top"><img src="../media/readme/phone-auto-answer.webp" width="220" alt="AI 전화의 받기 탭: 자동 응답이 대기 중이고, 받을 상대, 기다릴 시간, 항상 직접 받을 사람, 인사말, AI에게 줄 지시를 설정할 수 있습니다" /><br/><b>대신 전화를 받고, 볼일이 있으면 대신 걸어 줍니다</b><br/><sub>끊고 나면 요약과 할 일을 정리해 줍니다</sub></td>
<td align="center" valign="top"><img src="../media/readme/data-app-usage.webp" width="220" alt="최근 7일 동안 가장 많이 쓴 앱을 물으면, Mika가 휴대폰의 사용 통계를 직접 읽어 몇 초 만에 순위를 매깁니다" /><br/><b>"최근 7일 동안 내가 가장 많이 쓴 앱은?"</b><br/><sub>앱을 열지 않고 몇 초 만에 순위 정리</sub></td>
<td align="center" valign="top"><img src="../media/readme/auto-daily-issues.webp" width="220" alt="&quot;매일 아침 8시에 GitHub의 wangzan101/Mika에 새로 올라온 issue를 확인해서 버그만 골라 순위를 매겨 줘&quot;라고 말하면, Mika가 순위 기준을 정하고 매일 08:00에 실행되는 예약 작업을 확인합니다" /><br/><b>"매일 8시에 새 issue를 확인해서 버그 순위를 매겨 줘"</b><br/><sub>예약 작업을 만들어 제시간에 실행</sub></td>
</tr>
</table>

이렇게도 말해 보세요:

- **앱**: "단톡방에서 오늘 무슨 얘기 했는지 정리해 줘", 기본 디지털 어시스턴트로 설정하면 전원 버튼을 길게 눌러 지금 화면과 함께 호출 <sub>(어떤 앱이든 동작, 루팅도 앱별 연동도 필요 없음. 로그인, 인증 코드, 결제는 사용자에게 넘깁니다)</sub>
- **웹**: "이 이어폰 평이 어떤지 찾아보고 장단점을 정리해 줘", "이 논문 PDF를 내려받아서 한국어로 번역해 줘" <sub>(PC급 브라우저 내장, 로그인 상태 유지, 다운로드와 업로드 지원)</sub>
- **파일**: "이 녹음을 받아 적어서 회의록으로 정리해 줘", "이 스크린샷들에 있는 표를 엑셀 하나로 합쳐 줘" <sub>(대화마다 Python, Node, 셸을 실행하는 Linux 샌드박스)</sub>
- **만들기**: 사진을 보내며 "배경을 해변으로 바꿔 줘", "이 사진으로 5초짜리 동영상 만들어 줘" <sub>(이미지는 OpenAI 또는 Gemini, 동영상은 Volcengine Ark Seedance 또는 OpenAI, 모두 내 키로)</sub>
- **전화**: "수리 기사님께 전화해서 내일 몇 시에 에어컨 고치러 올 수 있는지 물어봐 줘", 통화가 끝나면 후속 메시지 초안 작성 <sub>(표준 모드는 음성 인식 → 채팅 모델 → 음성 합성으로 어떤 모델이든 쓸 수 있고, 실시간 모드는 OpenAI Realtime, Volcengine Ark Doubao 또는 Google Gemini Live)</sub>
- **휴대폰 데이터**: "내일 회의를 4시로 옮기고 참석자 모두에게 문자 보내 줘", "방금 온 인증 코드 뭐였지?", "방해 금지 모드 켜고 내일 7시에 꺼 줘"
- **자동화**: "이 쇼핑 앱들 출석 체크 해 주고, 앞으로 매일 8시에도 해 줘", "이거 50달러 넘게 떨어지면 알려 줘"
- **미니 앱**: "물 마신 양 기록하는 앱 만들어 줘", "이번 주에 물 얼마나 마셨어?" <sub>(Mika가 채팅에서 만드는 작은 도구로, 각자 데이터와 화면이 있고 예약 작업이나 알림도 여기에 기록할 수 있습니다)</sub>

## 어디서든 부르기

<table>
<tr>
<td align="center" width="26%"><img src="../media/readme/remote-wechat.webp" width="180" alt="WeChat에서 Mika에게 &quot;GitHub에서 wangzan101/Mika가 Star 몇 개인지 확인하고 스크린샷 보내 줘&quot;라고 보내면, Mika가 백그라운드에서 확인한 뒤 글과 스크린샷을 WeChat으로 돌려보냅니다" /><br/><b>밖에 있을 땐 WeChat으로 한마디</b><br/><sub>결과는 WeChat으로 돌아옵니다. Feishu도 됩니다</sub></td>
<td align="center" width="74%"><img src="../media/readme/remote-computer.webp" width="700" alt="왼쪽은 컴퓨터의 Claude가 한 문장으로 작업을 넘기는 모습, 오른쪽은 휴대폰의 Mika가 백그라운드 화면에서 SUV 판매 순위를 여는 모습이며, 결과는 컴퓨터로 돌아갑니다" /><br/><b>컴퓨터의 AI 에이전트도 일을 맡길 수 있습니다</b><br/><sub>Claude Code나 Codex에서 한 문장이면 휴대폰에서 처리됩니다(<a href="../computer.en.md">컴퓨터에서 Mika 쓰기</a>)</sub></td>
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

| 어디서 | 어떻게 |
|---|---|
| **플로팅 캡슐** | 어떤 앱에서든 캡슐을 탭하고 **이 화면에 대해 묻기**를 고르면 보고 있는 화면을 보냅니다: "이거 뭐라고 답하지?", "이 가게들 저장해 줘". 글로 쓰거나 말로 해도 됩니다 |
| **전원 버튼 길게 누르기** | Mika를 기본 디지털 어시스턴트로 설정하면, 길게 눌러 지금 화면과 함께 부를 수 있습니다 |
| **전화** | 대신 전화를 받고 걸어 준 뒤, 요약과 후속 메시지를 정리해 줍니다 |

## 3단계로 시작하기

1. **설치**: [Releases](https://github.com/wangzan101/Mika/releases/latest)에서 APK를 내려받습니다.
2. **모델 연결**: 설정 › 모델에서 API 키를 입력하거나, ChatGPT, xAI, OpenRouter 계정으로 바로 로그인합니다([모델과 로그인](../models.en.md)). 모델 요금은 제공업체 가격대로 청구되며, Mika 자체는 무료입니다.
3. **휴대폰 앱을 조작하게 하려면**: 설정의 "Set up phone control" 마법사를 따라 휴대폰에서 무선 디버깅을 한 번 페어링합니다([설정 가이드](../setup-guide.en.md)). 채팅, 웹, 파일 작업만 할 거라면 이 단계는 건너뛰어도 됩니다.

이제 말을 걸어 보세요: "내일 아침 9시 40분이랑 10시에 알람 맞춰 줘".

> 💡 컴퓨터가 옆에 있나요? 이 문장을 컴퓨터의 AI 에이전트에게 보내면 대신 설치해 줍니다:<br/>
> `https://github.com/wangzan101/Mika/blob/main/docs/install-with-agent.en.md 의 단계에 따라, USB로 연결된 Android 휴대폰에 Mika를 설치해 줘.`

## 그 밖에

<table>
<tr>
<td align="center" width="25%"><img src="../media/readme/skip-splash-ad.webp" width="150" alt="앱 시작 광고가 자동으로 건너뛰어집니다" /><br/><sub>앱 시작 광고, 눈 깜짝할 새 건너뛰기</sub></td>
<td align="center" width="25%"><img src="../media/readme/ask-screen-reply.webp" width="150" alt="문자가 오면 캡슐을 탭해 이 화면에 대해 &quot;뭐라고 답하지?&quot;라고 묻고, Mika가 몇 가지 경우에 맞춘 답장을 제안합니다" /><br/><sub>이 화면에 대해 묻기: "뭐라고 답하지?"</sub></td>
<td align="center" width="25%"><img src="../media/readme/teach-skill.webp" width="150" alt="자동차 앱에서 SUV 판매 순위를 찾는 방법을 Mika에게 가르치면, 한 번 시연한 뒤 그 단계를 스킬로 만듭니다" /><br/><sub>한 번 보여 주면 배웁니다</sub></td>
<td align="center" width="25%"><img src="../media/readme/memory-preference.webp" width="150" alt="&quot;앞으로 커피는 항상 얼음 적게&quot;라고 말하면 기억 페이지에 새 취향이 추가됩니다" /><br/><sub>한 번 말하면 계속 기억합니다</sub></td>
</tr>
</table>

- **일하는 중에도 대화**: 작업 중 언제든 내용을 더하거나 고치거나 멈출 수 있습니다. 멈춘 뒤 "계속"이라고 하면 멈춘 곳부터 이어서 합니다.
- **저장한 작업과 여러 단계 작업**: 자주 하는 말은 빈칸이 있는 템플릿으로 저장하고, 여러 단계를 이어 두면 순서대로 처리합니다.
- **눌러서 말하기**: 휴대폰 내장 음성 인식, 십여 곳의 음성 서비스, 또는 오프라인 음성 팩을 쓸 수 있습니다.
- **확장**: MCP 서버(Notion, GitHub 등, 안내에 따라 설정)와 플러그인, Feishu 봇([Feishu](../feishu.en.md)).
- **모든 단계를 확인**: 단계마다 무엇을 탭하고 입력했는지 다시 볼 수 있고, 토큰 사용량을 날짜별·제공업체별로 볼 수 있습니다.

기본적으로 결제, 전화, 앱 삭제나 초기화 전에 먼저 묻습니다. 묻지 않고 끝까지 하게 하려면 설정 › 휴대전화 제어에서 **자율 모드**를 켜세요([Mika가 먼저 묻는 일](../modes.en.md)). 각 기능의 세부 사항은 [기능 자세히 보기](../features.en.md)에 있습니다.

<details>
<summary>사용 지식이 준비된 앱과 사이트(목록에 없어도 그냥 쓸 수 있습니다)</summary>

전체 목록은 영어판 README의 [And more](../../README.md#and-more)에 있으며, 내장 지식에 맞춰 자동으로 갱신됩니다.

</details>

<details>
<summary>지원하는 모델 제공업체</summary>

내장된 제공업체 프리셋과 "Custom"으로 연결할 수 있는 API 종류는 영어판 README의 [And more](../../README.md#and-more)에 목록이 있으며, 코드에 맞춰 자동으로 갱신됩니다.

API 키 없이 ChatGPT(Plus / Pro), xAI / Grok, OpenRouter 계정으로 로그인할 수도 있습니다. 모델을 추가하는 방법과 서비스별 로그인 시 주의할 점은 [모델과 로그인](../models.en.md)에 정리해 두었습니다.

</details>

## 지원하는 휴대폰

채팅, 웹, 파일은 Android 10부터, 앱 조작은 Android 12부터 되며 **Android 14 이상을 권장**합니다. 내 휴대폰에서 될지 모르겠다면 설정 › 휴대전화 제어 › **호환성 자가 점검**을 실행해 보세요. 1분 정도 걸리고, 결과를 한 번에 [저희에게 보낼 수 있습니다](https://github.com/wangzan101/Mika/issues/new?template=device-report.yml).

<details>
<summary>자세한 요구 사항</summary>

| | 요구 사항 |
|---|---|
| 채팅, 웹, 파일 | Android 10 이상 |
| 휴대폰 앱 조작 | Android 12 이상. **Android 14 이상 권장**(백그라운드 화면이 자체 포커스를 가져서 메인 화면에서 타이핑하는 데 방해가 되지 않고, 여러 대화의 작업을 동시에 실행할 수 있습니다) |
| Linux 샌드박스 | arm64 기기 |
| AI 전화 | 휴대폰의 통화 오디오에 따라 다르며, 일부 기종에서는 상대방이 AI 목소리를 듣지 못합니다 |

</details>

## 개인정보와 안전

- **Mika 서버는 없습니다**: 내가 한 말과 화면 내용은 직접 설정한 모델 제공업체에만 전송됩니다. API 키는 암호화되어 휴대폰에 저장되고, 기억·대화·실행 기록은 기기에만 남으며(휴대폰을 바꿀 때 Android 백업과 기기 이전으로 옮겨집니다. 키는 제외), 업데이트 확인은 GitHub와 「정보」에 있는 업데이트 미러에만 접속합니다(미러는 기본으로 켜져 있으며 수정하거나 끌 수 있습니다).
- 기억에는 내가 분명히 말한 취향과 방식만 남고, 언제든 보고 고치고 지울 수 있습니다. 비밀번호, 인증 코드, 카드 번호는 기억해 달라고 할 때만 저장합니다.
- 다른 회사의 앱이나 사이트를 자동으로 조작하면 이용 약관에 어긋날 수 있으니 스스로 판단하세요. 중요한 일은 결과를 확인하세요([면책 조항](../disclaimer.en.md)). WeChat 같은 앱은 자체 위험 관리가 있어서 자동으로 조작하면 보안 경고를 띄우거나 로그인을 제한할 수 있어요. 빈도를 조절하고 중요한 계정은 신중하게 사용하세요.

<details>
<summary><b>자주 묻는 질문</b></summary>

**무선 디버깅이 저절로 꺼져요?** Android는 Wi-Fi를 바꾸거나 재부팅하면 무선 디버깅을 끕니다. 허용해 두면 Mika가 알아서 다시 켭니다. 그래도 연결되지 않으면 "Set up phone control"로 돌아가 다시 페어링하세요.

**무선 디버깅 메뉴가 안 보여요?** 이 항목이 아예 없는 휴대폰 시스템도 있습니다. 그럴 땐 컴퓨터에서 USB로 휴대폰 도우미를 실행할 수 있습니다. [설정 가이드](../setup-guide.en.md)를 보세요.

**읽지 못하거나 캡처되지 않는 화면이 있어요?** 결제나 비밀번호 입력 같은 화면은 스크린샷이 막혀 있어서, Mika가 직접 처리해 달라고 요청합니다.

**내 컴퓨터에서 돌리는 모델도 쓸 수 있나요?** 네. 제공업체로 "Custom"을 고르고 로컬 네트워크 주소를 입력하면 됩니다.

**앱이 한국어를 지원하나요?** 네. 앱 화면은 한국어와 영어, 아랍어, 페르시아어, 중국어 간체, 중국어 번체, 일본어, 스페인어, 포르투갈어, 러시아어, 인도네시아어, 터키어, 베트남어로 제공되며 시스템 언어를 따라갑니다(설정 › 언어 및 화면에서도 바꿀 수 있습니다). 내장된 앱·사이트 지식은 중국어로 쓰여 있지만 문제 될 것은 없습니다. 모델이 잘 읽고, Mika에게는 한국어로 말하면 됩니다.

**업데이트는 어디서 받나요?** 이 저장소의 [Releases](https://github.com/wangzan101/Mika/releases)에서만 배포합니다. 앱의 Mika 정보 › 업데이트 확인에서도 바로 업데이트할 수 있습니다.

더 많은 질문과 답은 [FAQ](../faq.en.md)에 있습니다.

</details>

## 작동 방식

휴대폰 도우미는 무선 디버깅으로 실행되고(페어링은 한 번만), 별도의 가상 화면에서 앱을 엽니다. Mika는 UI 구조를 읽고, 그것만으로 부족하면 스크린샷을 본 뒤 다음에 무엇을 탭할지 정합니다. 전체 설계는 [아키텍처 설명](../dev/architecture.md)에 있습니다.

<details>
<summary>구조도</summary>

```mermaid
flowchart LR
    you["내가 한 말"] --> mika["Mika<br/>(내 휴대폰에서)"]
    mika <--> model["내가 고른 모델 제공업체"]
    mika --> screen["백그라운드 화면<br/>휴대폰 도우미 + 접근성"] --> apps["휴대폰의 앱"]
    mika --> web["내장 브라우저"] --> sites["웹사이트"]
    mika --> data["휴대폰 데이터<br/>문자, 캘린더, 연락처…"]
    mika --> box["Linux 샌드박스"]
    mika --> call["전화<br/>실시간 음성"]
```

</details>

## 커뮤니티와 기여

- **문서**: 모든 문서와 추천 읽기 순서는 [문서 목록](../README.en.md)에 있습니다
- **커뮤니티**: [X 그룹 채팅](https://x.com/i/chat/group_join/g2116926829198246025/48B52j5svL)에 참여하세요. WeChat으로 작성자에게 연락하려면 앱의 Mika 정보 › 개발자에게 연락에 있는 QR 코드를 스캔하세요(친구 신청에 "Mika"라고 적어 주세요)
- **작성자 팔로우**: X [@wangzan101](https://x.com/wangzan101)
- **문제 신고**: [Issue 열기](https://github.com/wangzan101/Mika/issues/new/choose). 앱의 Mika 정보 › 의견 보내기에서 진단 정보를 첨부할 수 있습니다
- **기여하기**: 가장 쉬운 시작은 앱이나 사이트의 사용 지식을 보태는 것입니다(일반 텍스트라 코드를 몰라도 됩니다). 코드 기여도 환영합니다. [기여 가이드](../../.github/CONTRIBUTING.md)를 보세요

<p align="center"><a href="https://github.com/wangzan101/Mika"><picture><source media="(prefers-color-scheme: dark)" srcset="../media/readme/star-card.ko.dark.svg" /><img src="../media/readme/star-card.ko.light.svg" width="640" alt="Mika가 시간을 아껴 줬다면 Star를 눌러 주세요. 더 많은 사람이 Mika를 찾는 데 도움이 됩니다." /></picture></a></p>

## Star History

<a href="https://star-history.com/#wangzan101/Mika&Date">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="https://api.star-history.com/svg?repos=wangzan101/Mika&type=Date&theme=dark&v=20261125-2135" />
    <img alt="Star History Chart" src="https://api.star-history.com/svg?repos=wangzan101/Mika&type=Date&v=20261125-2135" width="600" />
  </picture>
</a>

## 기여자

Mika에 함께해 주신 모든 분께 감사드립니다:

<a href="https://github.com/wangzan101/Mika/graphs/contributors">
  <img src="https://contrib.rocks/image?repo=wangzan101/Mika&max=100&columns=12" alt="Contributors" />
</a>

## 라이선스

[Apache-2.0](../../LICENSE) · [NOTICE](../../NOTICE) · [서드파티 구성 요소](../../licenses/THIRD_PARTY_NOTICES.md)
