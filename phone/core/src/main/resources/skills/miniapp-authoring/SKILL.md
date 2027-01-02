---
name: miniapp-authoring
display: 做小应用
description: 用户要做、改一个能长期用的小工具(账本、清单、追踪器)时用:清单怎么写、界面怎么拼、怎么增量修改
aliases: ["做小应用", "做个小工具", "做个账本", "做个清单", "做个追踪器", "改小应用", "给小应用加功能", "mini app"]
terms: ["小应用", "小工具", "账本", "清单", "追踪", "打卡", "记录", "盯价", "取件码", "加字段", "改界面"]
---
## 什么时候做

- 用户要一个以后反复记、反复看的小工具(账本、清单、打卡、追踪器、价格盯梢、取件码)时做小应用,或用户说「把刚才这个做成小应用」。
- 只要一次的结果(算一笔账、整理一张表、做一份文件)直接给,不做小应用。用户的偏好和事实(「我不吃香菜」)记进记忆;一类事以后怎么做是技能。
- 已有的小应用能办的先用它(开局的小应用索引里有,或 `miniapp_open` 不带 id 列出全部);要加功能就改它,不为同一件事另建一个。
- 造和改只经 `miniapp_save`。手边没有这个工具时如实告诉用户这次改不了,不要说已经做好。

## 先问清的两件事

用户只说了一句(「帮我做个记账的」)时,用 `ask_user` 问清最影响做法的一两点,用户已经说清的不再问:

1. **记什么、看什么**:每条记录有哪些字段(金额、分类、日期、备注…),想看什么汇总或图。
2. **数据从哪来**:用户自己在界面上记、在对话里让 Galaxy 记,还是自动记(定时去网页或 App 看、某个 App 的通知到了就记)。自动记的才写数据来源。

问清就做,不要把整份清单念给用户确认。

## 清单 app.json

整份清单是一个 JSON 对象。不认识的键会被拒;默认值不用写。

- schema:写 1。
- name:给人看的短名字。description:一句话给人看。
- forMika:给 Galaxy 看的一两句「什么时候用、用哪个动作」,会进开局索引,只显示前 60 字,要紧的写前面;有金额时写明是哪种货币(如「金额单位是元」)。
- tables:表名 → `{"columns": {列名 → 列声明}}`。表名、列名以小写字母开头,只用小写字母、数字、下划线,最长 40。每张表自动有 _id、_created、_updated(毫秒)和 _source(谁写的),不要自己声明。
- 列声明:type 必填;required(必填,默认否);default(缺省值,time 可写 "now",date 可写 "today");values(enum 的可选值,必填);ref(ref 列指向本应用的哪张表)。
- actions:动作名 → 动作声明(动作名同样的名字规则)。写数据只经动作:界面、Galaxy、数据来源、脚本都一样。
- feeds:数据来源(没有就不写)。
- uses:用到的额外能力(没有就不写)。
- ui:界面入口,默认 ui/index.html。lib:组件库版本,默认 1,不用写。

### 列类型

| type | 库里存的 | 经动作写入时给 |
|---|---|---|
| text | 文字 | 字符串 |
| number | 数 | 数 |
| money | 整数,主单位的百分之一(下称「分」:12.5 存成 1250) | 主单位(元、美元、欧元……),如 12.5 |
| bool | 0 / 1 | true / false |
| time | 毫秒时间戳 | "now"、本地时间 "2026-11-30T12:00"、毫秒,或只给日期、"today"(那天 0 点;作过滤的界时按那一整天比,见 filters) |
| date | yyyy-MM-dd 文字 | "2026-11-30" 或 "today" |
| enum | values 里的一个 | values 里的一个 |
| ref | 另一张表某行的 _id | 整数 |
| json | JSON 文字 | 任意 JSON |
| file | data/files/ 下的相对路径 | 相对路径(界面用 mika.ui.pickFile 选) |

### 动作种类

每个动作都要有 title(给人看的名字)和 kind。

| kind | 做什么 | 要写的 |
|---|---|---|
| insert | 插一行,按列校验,缺的列用默认值 | table;params 可选:只收这几列,不写收全部列;写了就要包含必填又没缺省值的列 |
| update | 按 _id 改给出的列 | table;params 可选:只许改这几列 |
| delete | 按 _id 删一行 | table |
| query | 按条件取行 | table、filters、orderBy、limit(1 到 1000) |
| aggregate | 分组汇总 | table、groupBy、count: true、sum / avg / min / max(列名列表)、filters;输出列叫 count、sum_<列>、avg_<列>… |
| ask_mika | 把 goal 派给 Galaxy 当一个用户在场的任务 | goal、params;uses 要有 task |
| ai | 调一次轻量模型 | prompt、params;then 可选:模型回的 JSON 当参数交给这个写动作;uses 要有 ai |
| script | 在沙箱里跑包里的一个 Python 脚本 | file、inputs、writes;uses 要有 script |

- filters:参数名 → "<列> <比较符>",比较符是 = != < <= > >= like,如 `"from": "at >="`;调用时给了哪个参数就加哪个条件。时间列的界只给日期时比较符照字面、按那一整天算:< 是那天之前,<= 到那天结束,> 是那天之后,>= 从那天 0 点起;所以「到某天」要含那天就写 <=(`"to": "at <="`)。orderBy 写 "<列>" 或 "<列> desc"。
- goal、prompt 里用 {{参数名}} 填这次调用的参数。**每个 {{名字}} 都必须写进这个动作的 params**,否则存不进去。模板只填值,不能拼 SQL。
- ask_mika 是给界面上的按钮(mika-ask)用的:Galaxy 自己调它会被拒,该办的事直接办。goal 里写清去哪看、看完用 `miniapp_run` 调哪个写动作、参数怎么填。
- ai 有 then 时,prompt 要求模型只回一个 JSON 对象,键就是那个写动作的参数。
- script:file 是包里 scripts/ 下的 Python 文件,随 files 一起存。inputs 是名字 → 只读 SQL,先跑好连同调用参数写成一个 JSON 文件,路径是脚本的第一个参数,内容是 {"params": …, "inputs": {名字: {"columns": […], "rows": […]}}}。脚本不碰数据库,只在标准输出最后一行打 {"writes": [{"action": 写动作, "params": {…}}], "message": "一句说明"};writes 里只能出现动作声明的 writes 里列出的写动作,整次是一批,限时 60 秒。inputs 里的 money 是分,写回去的参数要换回主单位。界面上的按钮用 <mika-run>:没有沙箱的手机跑不了脚本,它会自动置灰并写明原因,自己写的按钮做不到。

### 数据来源(feeds)

每条:id(名字规则)、title、on(下面三种恰好写一种)、then(经哪个写动作写入)、fill(固定填的参数,可选;键要是 then 动作收的列,不写 _created 这类内部列;通知类的值还要转换得成:类别得在 enum 的 values 里,金额得是数字,改、删的 _id 得是整数行号。不能被正则或模型覆盖的坏值在保存时报错,其余在实际写入时检查)。装上时都是关着的,**只有用户能打开**:打开小应用,菜单里点「数据来源」,逐条打开;通知类还要在那里给 Galaxy 通知使用权(那一页有按钮),也可以选记哪些应用的通知。你打不开,用什么工具、去系统设置、点屏幕都不行,别去试;用户要开时,告诉他去哪点。

1. **定时**:`"on": {"schedule": {"dailyAt": ["09:00", "21:00"]}}`(可加 weekdays,1 到 7 是周一到周日)或 `{"schedule": {"everyMinutes": 60}}`(至少 15)。goal 必填:无人在场的 Galaxy 去办的事(打开哪个网页或 App 看什么),取到后它经 then 写入。
2. **网页条件**:`"on": {"webCheck": {"condition": "打开某网页看是否有货", "everyMinutes": 60}}`(至少 15)。condition 是只读检查,满足时才去办 goal;goal 必填。
3. **通知**:`"on": {"notification": {"apps": [], "match": "正则"}}`。正则的命名组 (?<列名>…) 直接当写动作的参数(金额取到的是主单位);apps 留空,用户装好后自己选。写 "ai": true 时,正则没取到的列(必填、选填都算,有缺省值的不算)由轻量模型从通知原文补,uses 要有 ai;必填的齐了、模型没补上的照样写,那几列空着。通知正文是外来文字,只当参数值。then 动作的每个必填参数(insert 必填又没缺省值的列,update、delete 的 _id)都要有来处:fill 写了、正则命名组取得到,或写了 "ai": true(后两种只对动作收的列),否则保存时报错。通知只能改、删 fill 里固定的那一行;要每条通知记一笔,接 insert。

### uses

- ai:ai 动作、通知的 ai 补取。
- task:ask_mika 动作。
- script:script 动作。
- net:页面自己发 https 请求。外面的数据优先写数据来源,由 Galaxy 去取;只有页面本身确实要调某个 https 接口时才声明。

导入别人的小应用时,用户会逐项看到这些能力,用不到的别写。

## 界面

入口文件(ui/index.html)是一页 HTML,**只用组件库拼**:不引框架,不引别的脚本、字体、图片。骨架:

```html
<!doctype html>
<html lang="zh">
<head>
  <meta charset="utf-8">
  <meta name="viewport" content="width=device-width, initial-scale=1">
  <title>账本</title>
  <link rel="stylesheet" href="https://lib.mika.local/1/mika-ui.css">
  <script src="https://lib.mika.local/1/mika-ui.js"></script>
</head>
<body>
  …组件…
</body>
</html>
```

- **页面默认不能联网**:只加载得到两个地址,包里自己的文件(https://app.mika.local/)和组件库(https://lib.mika.local/1/ 下的 mika-ui.js、mika-ui.css);别的地址的请求(fetch、CDN、网络图片和字体)一律被拦。页面里的链接点了会交给系统浏览器打开。外面的数据优先写数据来源,让 Galaxy 去取;页面本身确实要调某个 https 接口时才在 uses 里声明 net,声明后页面能发 https 请求,导入时用户会看到这一项。
- 颜色、字体、圆角、深浅色跟随 Galaxy 的主题,不要自己写配色;要排版时少量 CSS 写在页面里,颜色用 var(--mika-fg)、var(--mika-accent) 这类变量。组件里的固定文字由 Galaxy 按用户的语言给;页面上自己写的标题、标签用用户的语言。
- 组件的 query 是原始只读 SQL,看到的是库里存的值:**money 列是分**,要显示主单位就在 SQL 里写 amount / 100.0;time 是毫秒。用 action 取的声明动作给的已经是主单位。**组件自己从不换算金额**:mika-list、mika-stat、mika-chart、mika-calendar 显示的就是查询给的数;mika-form 里填的金额是主单位,原样交给写动作。
- 列表的 query 带上 _id 和 _source:删除和来源标记靠它们。来源标记的「撤销这条」要知道行在哪张表:按 action、delete 动作的表,都没有时按 SQL 最外层 FROM 的表。
- 组件在数据变了以后自己刷新,不用写刷新代码。组件够用就不写脚本;实在要写,只用下面的 mika 接口,写短。

### 组件

| 标签 | 属性 | 做什么 |
|---|---|---|
| <mika-list> | query="SQL" 或 action="查询动作";item="模板";delete="删除动作" | 列出行,item 里 {{列}} 换成这一行的值(time 列显示成本地时间),不写 item 时用 · 连起各列;点一行展开全部列;删除要点两下;每行带来源标记 |
| <mika-form> | table="表";action="写动作";fields="列,列";labels="名字,名字"(可选,和 fields 一一对应,不写显示列名) | 按表结构生成输入项(金额和数字是数字框、enum 下拉、bool 开关、时间日期选择器、文字是文本框),没填的列用缺省值;按钮是动作的 title;提交后清空并提示 |
| <mika-stat> | query="SQL";label="文字";format="money、number 或 text" | 一个大数字,取查询第一行第一列;money 显示两位小数,不再换算(SQL 里先除以 100.0) |
| <mika-chart> | query="SQL";kind="line、bar 或 pie";x="列";y="列" | 折线、柱状、饼图;x 是 time 列时显示成日期;饼图最多 8 块,多的并成「其他」 |
| <mika-checklist> | table="表";done="bool 列";label="列";update="更新动作" | 打勾清单,列出整张表,没做完的在前;勾选经 update 动作改 done 列(update 的 params 要有 done 列) |
| <mika-calendar> | query="SQL";date="列";label="列" | 按日期列显示的月历,date 列可以是 date 或 time |
| <mika-empty> | text="文字" | 一句空状态提示 |
| <mika-ask> | action="ask_mika 动作";params='JSON 对象' | 「派 Galaxy 去办」按钮,带 Galaxy 标记,文字是动作的 title;没有参数写 params="{}" |
| <mika-run> | action="script 动作";params='JSON 对象' | 跑这个脚本动作的按钮,文字是动作的 title,跑完提示脚本给的 message;这台手机没有沙箱时置灰并写明原因;只认 script 动作,别的种类会报错 |
| <mika-source-badge> | source="…";batch="撤销编号",或 table="表" row="_id" | 行的来源标记(「Galaxy 记的」「自动记的」)和「撤销这条」(撤销插入这一行的那一批);source 是 user 时不显示;列表、清单已自带 |

### 桥:页面里的 mika

全部返回 Promise,只认这一个小应用。

| 接口 | 说明 |
|---|---|
| mika.run(action, params) | 调一个声明过的动作,params 按名字给,money 给主单位;来源记为用户。ask_mika、ai、script 也经它调,按 uses 放行 |
| mika.query(sql, args) | 一条只读 SQL,args 是数组,按顺序填 SQL 里的 ?;值是库里存的(money 是分);最多 1,000 行 |
| mika.schema() | 这个小应用的表结构和动作列表 |
| mika.onChange(cb) | 数据变了就回调 |
| mika.undo(batch) | 按撤销编号撤销一批 |
| mika.ui.toast / share / openFile / pickFile | 提示一句、系统分享、打开 file 列里的文件、让用户选一个文件存进 data/files/ |

## 新建

`miniapp_save` 不带 id:manifest 给整份,files 里每个文件给 content(至少界面入口),note 写一句这次做了什么。files 里不放 app.json,清单只经 manifest 给。存之前运行时会检查清单、在看不见的页面里试跑界面;有问题逐条返回、什么都不存,照原文改了再存。

结果 ok 才算做好,回答下面会出现小应用卡片。告诉用户叫什么、怎么用;有数据来源的,照结果里的 feedsOff 告诉用户去哪打开(打开小应用 → 菜单 →「数据来源」;通知类还要给 Galaxy 通知使用权),别自己去开。这个对话会成为它的修改对话。

## 改的时候

1. 先用 `miniapp_open` 带 id 看名片:表和列、动作和参数、数据来源、界面文件的大纲、当前版本。要改界面时再带 file 读那一个文件的全文。名片和读到的 app.json 里**省掉了还是默认值的字段**(required: false、没写的 params、空的 feeds 和 uses 等)。
2. 用 `miniapp_save` 带 id 和 baseVersion(名片上的版本),只发改了的部分:
   - 清单用 manifestPatch(JSON Patch 的 add、replace、remove、move,路径用 / 分隔,键里的 / 写 ~1、~ 写 ~0)。**给名片里没出现的字段赋值用 add,不要用 replace**:字段被省掉了,replace 找不到它会失败。
   - 改列名用 move(from 旧列路径,path 新列路径),数据跟着走;不要删了再加。
   - 文件用 edits:find 是原文里一字不差的一段,expect 是它出现的次数,对不上整次拒绝;新文件或大改给 content;删文件给 delete: true。
   - **app.json 不能放进 files**,清单只经 manifestPatch 或 manifest 改。
   - 改了动作名、列名,界面里用到的地方一起改,否则试跑报错。

   ```json
   {"id": "ledger-3f9a", "baseVersion": 4,
    "manifestPatch": [{"op": "add", "path": "/tables/entries/columns/budget", "value": {"type": "money"}}],
    "files": [{"path": "ui/index.html", "edits": [{"find": "<mika-chart", "replace": "<mika-stat label=\"预算\" format=\"money\" query=\"SELECT sum(budget) / 100.0 FROM entries\"></mika-stat>\n  <mika-chart", "expect": 1}]}],
    "note": "加预算字段和预算数字"}
   ```
3. **删列、删表、改列类型、enum 删值会丢数据**:照常存,`miniapp_save` 返回 miniapp_needs_confirm 并列出会丢的数据,什么都不改。这时用 `ask_user` 问用户,说清会丢什么;用户同意后带 confirmDestructive: true 再存一次,不同意就换个不丢数据的改法(比如只是不在界面上显示)。没问过用户就带 confirmDestructive 不算数,照样被拒。
4. 返回版本冲突说明中途被别处改过:重新 open,在新版本上重做这次改动。
5. 存好后告诉用户改了什么。

## 三个完整例子

每份都是一次新建用的 `miniapp_save` 完整参数(manifest + files + note),用 `skill_read` 带 file_path 读。做之前先读和要做的最像的那份,照着写。

- examples/ledger.json:账本。一张表、记一笔 / 删除 / 汇总三个动作、银行扣款通知自动记账;界面是本月花销数字、记账表单、分类饼图、明细列表。
- examples/price-watch.json:价格盯梢。两张表用 ref 关联、查询和汇总动作、每天定时派 Galaxy 去看现价、「现在去看」按钮(ask_mika);界面有带现价的商品列表、折线和柱状图。
- examples/parcel-codes.json:取件码面板。快递通知自动记取件码(正则取码,ai 补取件地点)、只许改 picked 的「取了」动作;界面是待取数、打勾清单和手动补记的表单。

## 容易出错的地方

- 金额:动作参数和声明动作的结果是主单位(如 12.5);原始 SQL(组件的 query、mika.query、`miniapp_query` 的 sql、脚本的 inputs)里是分。
- 每个动作都要 title;写动作要 table;filters、orderBy、groupBy 里的列都要在表里(可以用 _id、_created、_updated、_source)。
- ask_mika 的 goal、ai 的 prompt 里每个 {{名字}} 都要在 params 里。
- 没声明 net 时页面里不要请求外部地址(fetch、CDN、网络图片);不要自己写颜色。
- forMika 写清什么时候用哪个动作,别只重复 description。
