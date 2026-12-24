import { config as defaultConfig, type Config } from "../config";
import * as defaultStore from "../storage/store";
import * as defaultLimiter from "../middleware/rateLimit";
import { createHttpUtils, type Handler } from "../utils/httpUtil";
import { createValidator } from "../utils/validate";
import { createReportSeqTracker } from "../reportSeq";

export function createReportsApi(
  config: Config = defaultConfig,
  store: ReturnType<typeof defaultStore.createStore> = defaultStore,
  limiter: ReturnType<typeof defaultLimiter.createRateLimiter> = defaultLimiter
) {
  const { recordBatch } = store;
  const { limitWrite, limitReport, probeReportIp } = limiter;
  const { jsonResponse, errorJson, readBody, safeJsonParse, errorResponseFrom } = createHttpUtils(config);
  const { cleanBatchReport, cleanReportEvent, cleanLabel } = createValidator(config);

  /**
   * 上报幂等高水位（epoch+seq，REPORT_IDEMPOTENCY=off 时置空走旧路径）。
   * 每实例一份：水位是运行期状态，重启即丢（设计 §7-4 接受的取舍）。
   */
  const seqTracker = config.REPORT_IDEMPOTENCY ? createReportSeqTracker() : null;

  const v0_skip: Handler = async (req, _url, ctx) => {
    if (!limitWrite(req, ctx.ip)) return errorJson(429, "rate limited");
    let body: string;
    try {
      body = await readBody(req);
    } catch (e: any) {
      return errorResponseFrom(e);
    }
    let parsed: any;
    try {
      parsed = safeJsonParse(body);
    } catch (e: any) {
      return errorResponseFrom(e);
    }
    const ev = cleanReportEvent(parsed);
    if (!ev) return errorJson(400, "invalid skip payload");
    // label 会持久化并经统计接口下发到所有端：cleanReportEvent 已做截断/回退，
    // 再过 cleanLabel 剥控制字符（跨端 UI/日志 注入防护）后入库
    recordBatch("legacy", [{ ...ev, label: cleanLabel(ev.label), eventId: undefined }]);
    return jsonResponse({ ok: true });
  };

  const v1_batchReport: Handler = async (req, _url, ctx) => {
    // 读体之前先按来源 IP 探测容量（不扣减），阻断未认证的大请求体内存放大
    if (!probeReportIp(req, ctx.ip)) return errorJson(429, "rate limited");
    let body: string;
    try {
      body = await readBody(req);
    } catch (e: any) {
      return errorResponseFrom(e);
    }
    let parsed: any;
    try {
      parsed = safeJsonParse(body, config.MAX_BATCH_EVENTS * 8 + 20);
    } catch (e: any) {
      return errorResponseFrom(e);
    }
    const cleaned = cleanBatchReport(parsed);
    if (!cleaned) return errorJson(400, "invalid batch report");
    if (!limitReport(req, ctx.ip, cleaned.deviceId)) {
      return errorJson(429, "rate limited");
    }
    // 幂等过滤（纯增量）：仅当客户端携带合法 epoch 且全部事件带 seq 时启用；
    // 旧客户端（无 epoch/seq）原样进入存储层，响应字段保持兼容。
    let events = cleaned.events;
    let seqDuplicates = 0;
    let gaps = 0;
    if (seqTracker && cleaned.epoch && events.every((e) => e.seq !== undefined)) {
      const filtered = seqTracker.filter(cleaned.deviceId, cleaned.epoch, events, (e) => e.seq!);
      events = filtered.events;
      seqDuplicates = filtered.duplicates;
      gaps = filtered.gaps;
    }
    const accepted = recordBatch(cleaned.deviceId, events);
    // duplicates = seq 高水位判重 + eventId 内容判重（两层去重口径不同，求和上报）
    return jsonResponse({
      ok: true,
      accepted,
      duplicates: seqDuplicates + (events.length - accepted),
      gaps,
    });
  };

  function dispose(): void {
    seqTracker?.dispose();
  }

  return { v0_skip, v1_batchReport, dispose };
}

export const { v0_skip, v1_batchReport } = createReportsApi();
