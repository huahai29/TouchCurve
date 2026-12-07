# TouchCurve 前后端协同开发要求 · 数据契约 v1.0

本契约用于下一阶段的客户端与云端联调。安卓端保存图表、计算数值并定位到原图。后端解析问题，并依据安卓端提供的计算结论组织讲解。双方通过 UTF-8 JSON 交换数据，下文用 TypeScript 类型描述字段。

## 1. 通用约定

- 字段名使用下文给出的大小写。所有列出的字段均须提供，允许未知的字段显式填 `null`。
- `schemaVersion` 固定为字符串 `"1.0"`。`chartId` 标识一张图，`revision` 从整数 1 开始，每次重新识别或修正图表数据后递增。
- `pointId` 和 `seriesId` 分别在同一图表版本内唯一。展示标签可以重复，查找和回图均使用 ID。
- 每个请求携带 `requestId`。后端在响应中原样返回请求标识和图表版本。安卓端将响应与发起请求时的上下文核对，图表已更新时提示用户重新提问。

```ts
type ChartRef = {
  schemaVersion: "1.0"
  chartId: string
  revision: number
}

type RequestRef = ChartRef & { requestId: string }
type Bounds = { min: number, max: number }
type PointRange = { startPointId: string, endPointId: string }
```

## 2. 安卓端图表格式

```ts
type Chart = ChartRef & {
  title: string | null
  xAxis: { name: string | null, points: Point[] }
  yAxis: { name: string | null, unit: string | null, domain: Bounds | null }
  series: Series[]
}

type Point = {
  pointId: string
  label: string | null
  xRatio: number
}

type Series = {
  seriesId: string
  name: string | null
  samples: { pointId: string, reading: Reading, heightRatio: number | null }[]
}

type Reading =
  | { quality: "exact", value: number }
  | { quality: "estimated", value: number, bounds: Bounds | null }
  | { quality: "missing", value: null, reason: string }
```

`series` 长度为 1 或 2，所有系列共用一条纵轴。`xAxis.points` 按原图从左到右排列，决定逐点导航的顺序。`xRatio` 从绘图区左端的 0 增至右端的 1，`heightRatio` 以底部为 0、顶部为 1。已知的纵轴范围须满足 `min < max`。

每个系列对每个横轴点恰好提供一条记录，通过 `pointId` 对齐。切换系列时保留当前点。数值缺失时保留该记录并给出原因。若刻度无法辨认但曲线位置可辨，客户端仍可用 `heightRatio` 播放走势。

图片估读值使用 `estimated`，播报时加“约”。若有可靠的误差边界，则满足 `bounds.min ≤ value ≤ bounds.max`；边界未知时填 `null`。手指在采样点之间滑动产生的插值只用于连续触听，逐点查数和问答以采样点为准。

## 3. 问题解析接口

**POST `/api/v1/chart/intent`** 接收问题、可引用的系列和横轴点，以及学生当前位置。原图保存在手机上。请求不含图片、文件路径或数值表。

```ts
type IntentRequest = RequestRef & {
  question: string
  context: {
    title: string | null
    series: { seriesId: string, name: string | null }[]
    points: { pointId: string, label: string | null }[]
    activeSeriesId: string
    currentPointId: string | null
  }
}

type Pair = [string, string]
type Operation =
  | { op: "lookup",  seriesId: string, pointId: string }
  | { op: "compare", seriesIds: Pair, pointId: string }
  | { op: "maximum", seriesId: string, range: PointRange | null }
  | { op: "max_gap", seriesIds: Pair, range: PointRange | null }
  | { op: "decline", seriesId: string, range: PointRange | null }

type IntentResponse = RequestRef & (
  | { status: "ok", operation: Operation }
  | { status: "clarify", message: string }
  | { status: "unsupported", message: string }
)
```

| 操作 | 安卓端计算规则 |
|---|---|
| `lookup` | 读取指定系列在指定点的数值和质量标记。 |
| `compare` | 读取同一点的两个系列，计算绝对差。 |
| `maximum` | 找到范围内指定系列的最高点，保留全部并列点。 |
| `max_gap` | 逐点比较两个系列的绝对差，保留全部并列最大点。 |
| `decline` | 查找指定系列连续下降的区间。相邻下降段合并；持平、上升或缺值会中断该区间。 |

`Pair` 须包含两个不同的有效系列 ID。`range: null` 表示整张图；指定范围时含两个端点，起点不能晚于终点。后端只引用请求上下文中已有的 ID。问题指代不清时返回 `clarify` 和需要学生补充的问题，超出支持范围时返回 `unsupported` 和原因。

## 4. 本地计算结论与回图

```ts
type Anchor =
  | { kind: "point", pointId: string, seriesIds: string[] }
  | { kind: "range", startPointId: string, endPointId: string, seriesIds: string[] }

type Finding = {
  factId: string
  status: "ok" | "uncertain" | "insufficient"
  text: string
  anchors: Anchor[]
  evidence: { pointId: string, seriesId: string, reading: Reading }[]
  difference: Reading | null
}
```

- `factId` 在本次计算结果中唯一。`text` 是可直接播报的本地结论。`evidence` 保存支持结论的原始采样读数。比较题的 `difference` 为绝对差，沿用纵轴单位；其他题型填 `null`。
- 确定的定量结论必须能回图核对。单点结论定位到该点，区间结论定位到起点并标出终点，并列结果保留所有位置。双线比较的锚点包含两个系列 ID，回图后切换相邻点时保持比较模式。
- 估读误差可能改变排名时，返回 `uncertain` 并说明原因；关键数据缺失导致无法判断时，返回 `insufficient`。不得据此播报唯一最大值。没有可核对位置时，`anchors` 为空数组，客户端不展示回图操作。

## 5. 云端讲解接口

**POST `/api/v1/chart/explain`** 用于将本地结论组织成语音讲解。只提交本次问题所需的结论及证据。

```ts
type ExplainRequest = RequestRef & {
  question: string
  unit: string | null
  findings: Finding[]
}

type ExplainResponse = RequestRef & {
  segments: { text: string, factIds: string[] }[]
}
```

后端仅依据 `findings` 生成讲解，保留估读、并列和无法判断等信息。每个含定量结论的片段必须引用支撑它的 `factId`。安卓端从对应的本地 `Finding.anchors` 取得回图位置；讲解不可用时，仍可播报本地 `Finding.text`。
