'use strict';

const http = require('http');
const crypto = require('crypto');
const os = require('os');
const { generateQrSvg } = require('./qrcode');

const PORT = Number(process.env.PARTRADAR_PORT || 18920);
const HOST = process.env.PARTRADAR_HOST || '0.0.0.0';
const BRIDGE_VERSION = '1.0.0';

// ---------------------------------------------------------------------------
// Network helpers
// ---------------------------------------------------------------------------
function getLanAddresses() {
  const ifaces = os.networkInterfaces();
  const candidates = [];
  for (const [name, addrs] of Object.entries(ifaces)) {
    if (!addrs) continue;
    for (const info of addrs) {
      if (info.family !== 'IPv4' || info.internal) continue;
      // Deprioritize virtual adapters (VMware, VirtualBox, WSL, Hyper-V, Docker)
      const lower = name.toLowerCase();
      const isVirtual = /vmware|vmnet|virtualbox|vbox|wsl|vethernet|hyper-v|docker|loopback|tailscale|zerotier/.test(lower);
      const isPrivateLan =
        info.address.startsWith('192.168.') ||
        info.address.startsWith('10.') ||
        /^172\.(1[6-9]|2\d|3[0-1])\./.test(info.address);
      candidates.push({
        name,
        address: info.address,
        priority: (isVirtual ? 10 : 0) + (isPrivateLan ? 0 : 5),
      });
    }
  }
  candidates.sort((a, b) => a.priority - b.priority);
  return candidates;
}

function getPrimaryLanIp() {
  const list = getLanAddresses();
  return list.length > 0 ? list[0].address : '127.0.0.1';
}

// ---------------------------------------------------------------------------
// Minimal RFC 6455 WebSocket wrapper (zero external dependencies)
// ---------------------------------------------------------------------------
const WS_GUID = '258EAFA5-E914-47DA-95CA-C5AB0DC85B11';

class WsConnection {
  constructor(socket) {
    this.socket = socket;
    this.buffer = Buffer.alloc(0);
    this.closed = false;
    this.fragments = [];
    this.onMessage = () => {};
    this.onClose = () => {};

    socket.on('data', (chunk) => this._onData(chunk));
    socket.on('close', () => this._handleClose());
    socket.on('error', () => this._handleClose());
  }

  _handleClose() {
    if (this.closed) return;
    this.closed = true;
    this.onClose();
  }

  _onData(chunk) {
    this.buffer = Buffer.concat([this.buffer, chunk]);
    while (this.buffer.length >= 2) {
      const b0 = this.buffer[0];
      const b1 = this.buffer[1];
      const fin = (b0 & 0x80) !== 0;
      const opcode = b0 & 0x0f;
      const masked = (b1 & 0x80) !== 0;
      let payloadLen = b1 & 0x7f;
      let offset = 2;

      if (payloadLen === 126) {
        if (this.buffer.length < 4) return;
        payloadLen = this.buffer.readUInt16BE(2);
        offset = 4;
      } else if (payloadLen === 127) {
        if (this.buffer.length < 10) return;
        const high = this.buffer.readUInt32BE(2);
        const low = this.buffer.readUInt32BE(6);
        payloadLen = high * 0x100000000 + low;
        offset = 10;
      }

      const maskLen = masked ? 4 : 0;
      const frameLen = offset + maskLen + payloadLen;
      if (this.buffer.length < frameLen) return;

      let maskKey = null;
      if (masked) {
        maskKey = this.buffer.subarray(offset, offset + 4);
        offset += 4;
      }

      const payload = Buffer.from(this.buffer.subarray(offset, offset + payloadLen));
      this.buffer = this.buffer.subarray(frameLen);

      if (masked && maskKey) {
        for (let i = 0; i < payload.length; i++) {
          payload[i] ^= maskKey[i & 3];
        }
      }

      if (opcode === 0x8) {
        // Close
        this.close();
        return;
      } else if (opcode === 0x9) {
        // Ping -> Pong
        this._sendFrame(0x0a, payload);
      } else if (opcode === 0x0a) {
        // Pong (ignore)
      } else if (opcode === 0x1 || opcode === 0x0) {
        this.fragments.push(payload);
        if (fin) {
          const full = Buffer.concat(this.fragments);
          this.fragments = [];
          try {
            this.onMessage(full.toString('utf8'));
          } catch (err) {
            logEvent('error', `WS 消息处理异常: ${err.message}`);
          }
        }
      }
    }
  }

  _sendFrame(opcode, payloadBuf) {
    if (this.closed || this.socket.destroyed) return false;
    const len = payloadBuf.length;
    let header;
    if (len < 126) {
      header = Buffer.alloc(2);
      header[0] = 0x80 | opcode;
      header[1] = len;
    } else if (len < 65536) {
      header = Buffer.alloc(4);
      header[0] = 0x80 | opcode;
      header[1] = 126;
      header.writeUInt16BE(len, 2);
    } else {
      header = Buffer.alloc(10);
      header[0] = 0x80 | opcode;
      header[1] = 127;
      header.writeUInt32BE(Math.floor(len / 0x100000000), 2);
      header.writeUInt32BE(len >>> 0, 6);
    }
    this.socket.write(Buffer.concat([header, payloadBuf]));
    return true;
  }

  sendJson(obj) {
    return this._sendFrame(0x01, Buffer.from(JSON.stringify(obj), 'utf8'));
  }

  ping() {
    return this._sendFrame(0x09, Buffer.alloc(0));
  }

  close() {
    if (this.closed) return;
    this.closed = true;
    try {
      this._sendFrame(0x08, Buffer.alloc(0));
    } catch (_) {}
    try {
      this.socket.end();
    } catch (_) {}
    this.onClose();
  }
}

// ---------------------------------------------------------------------------
// State & Pending RPCs
// ---------------------------------------------------------------------------
const state = {
  edaClient: null,
  edaConnectedAt: null,
  edaVersion: '',
  projectName: '',
  pcbName: '',
  rawComponents: [],
  groupedBom: [],
  bomUpdatedAt: null,
  lastHighlight: null,
  logs: [],
};

const pendingRequests = new Map(); // requestId -> { resolve, reject, timer }

function logEvent(level, message, detail = null) {
  const entry = {
    time: new Date().toLocaleTimeString('zh-CN', { hour12: false }),
    level,
    message,
    detail,
  };
  state.logs.unshift(entry);
  if (state.logs.length > 60) state.logs.length = 60;
  const tag = level.toUpperCase().padEnd(5);
  console.log(`[${entry.time}] [${tag}] ${message}`);
}

function normalizeLayer(layer) {
  const s = String(layer || '').toLowerCase();
  if (s.includes('bot') || s === '2' || s.includes('底')) return 'BOTTOM';
  return 'TOP';
}

function groupBomComponents(rawComponents) {
  const groups = new Map();
  for (const c of rawComponents) {
    const supplierId = (c.supplierId || '').trim().toUpperCase();
    const manufacturerId = (c.manufacturerId || '').trim();
    const value = (c.value || c.name || '').trim();
    const footprint = (c.footprint || '').trim();
    const designator = (c.designator || '').trim();
    const layer = normalizeLayer(c.layer);

    if (!designator) continue;

    const groupKey = supplierId
      ? `LCSC:${supplierId}`
      : manufacturerId
        ? `MPN:${manufacturerId.toUpperCase()}`
        : `VF:${value.toUpperCase()}|${footprint.toUpperCase()}`;

    let group = groups.get(groupKey);
    if (!group) {
      group = {
        groupKey,
        supplierId,
        manufacturerId,
        value: value || manufacturerId || supplierId || designator,
        footprint,
        requiredQty: 0,
        designators: [],
        topDesignators: [],
        bottomDesignators: [],
      };
      groups.set(groupKey, group);
    }

    group.requiredQty += 1;
    group.designators.push(designator);
    if (layer === 'BOTTOM') group.bottomDesignators.push(designator);
    else group.topDesignators.push(designator);
  }

  const naturalSort = (a, b) => a.localeCompare(b, undefined, { numeric: true, sensitivity: 'base' });
  const list = Array.from(groups.values());
  for (const g of list) {
    g.designators.sort(naturalSort);
    g.topDesignators.sort(naturalSort);
    g.bottomDesignators.sort(naturalSort);
  }
  list.sort((a, b) => naturalSort(a.designators[0] || '', b.designators[0] || ''));
  return list;
}

function sendEdaRpc(payload, timeoutMs = 4500) {
  return new Promise((resolve, reject) => {
    if (!state.edaClient || state.edaClient.closed) {
      reject(new Error('嘉立创EDA专业版插件尚未连接，请先在嘉立创EDA顶部菜单点击「立创料盘雷达 -> 连接本地桥接服务」'));
      return;
    }
    const requestId = crypto.randomBytes(8).toString('hex');
    const timer = setTimeout(() => {
      pendingRequests.delete(requestId);
      reject(new Error('等待嘉立创EDA响应超时，请确认已打开 PCB 文档且插件已启用外部交互权限'));
    }, timeoutMs);

    pendingRequests.set(requestId, { resolve, reject, timer });
    state.edaClient.sendJson({ ...payload, requestId });
  });
}

function resolvePending(requestId, data) {
  const pending = pendingRequests.get(requestId);
  if (!pending) return false;
  clearTimeout(pending.timer);
  pendingRequests.delete(requestId);
  pending.resolve(data);
  return true;
}

function handleEdaMessage(rawText) {
  let msg;
  try {
    msg = JSON.parse(rawText);
  } catch (err) {
    logEvent('warn', '收到无法解析的 EDA JSON 消息');
    return;
  }

  switch (msg.type) {
    case 'hello': {
      state.edaVersion = msg.edaVersion || '';
      state.projectName = msg.projectName || '当前嘉立创工程';
      state.pcbName = msg.pcbName || '';
      if (Array.isArray(msg.components)) {
        state.rawComponents = msg.components;
        state.groupedBom = groupBomComponents(msg.components);
        state.bomUpdatedAt = Date.now();
      }
      logEvent(
        'info',
        `嘉立创EDA已连接：${state.projectName}${state.pcbName ? ' / ' + state.pcbName : ''}（${state.rawComponents.length} 颗元件）`
      );
      break;
    }
    case 'bom_snapshot': {
      state.projectName = msg.projectName || state.projectName || '当前嘉立创工程';
      state.pcbName = msg.pcbName || state.pcbName || '';
      state.rawComponents = Array.isArray(msg.components) ? msg.components : [];
      state.groupedBom = groupBomComponents(state.rawComponents);
      state.bomUpdatedAt = Date.now();
      logEvent('info', `已同步工程 BOM：${state.groupedBom.length} 种物料，共 ${state.rawComponents.length} 颗元件`);
      if (msg.requestId) {
        resolvePending(msg.requestId, {
          ok: true,
          projectName: state.projectName,
          pcbName: state.pcbName,
          totalComponents: state.rawComponents.length,
          bom: state.groupedBom,
          updatedAt: state.bomUpdatedAt,
        });
      }
      break;
    }
    case 'highlight_result': {
      state.lastHighlight = {
        time: new Date().toLocaleTimeString('zh-CN', { hour12: false }),
        ok: Boolean(msg.ok),
        supplierId: msg.supplierId || '',
        manufacturerId: msg.manufacturerId || '',
        matchedCount: Number(msg.matchedCount || 0),
        designators: Array.isArray(msg.designators) ? msg.designators : [],
        topDesignators: Array.isArray(msg.topDesignators) ? msg.topDesignators : [],
        bottomDesignators: Array.isArray(msg.bottomDesignators) ? msg.bottomDesignators : [],
        message: msg.message || '',
      };
      logEvent(
        msg.matchedCount > 0 ? 'info' : 'warn',
        msg.message || `高亮结果：匹配 ${msg.matchedCount || 0} 颗`
      );
      if (msg.requestId) resolvePending(msg.requestId, state.lastHighlight);
      break;
    }
    case 'clear_result': {
      logEvent('info', '已清除画布高亮');
      if (msg.requestId) resolvePending(msg.requestId, { ok: true, message: '已清除高亮' });
      break;
    }
    case 'pong':
      break;
    default:
      logEvent('info', `收到 EDA 消息: ${msg.type || 'unknown'}`);
  }
}

// ---------------------------------------------------------------------------
// HTTP Helpers & Dashboard HTML
// ---------------------------------------------------------------------------
function sendJson(res, statusCode, body) {
  const payload = JSON.stringify(body);
  res.writeHead(statusCode, {
    'Content-Type': 'application/json; charset=utf-8',
    'Access-Control-Allow-Origin': '*',
    'Access-Control-Allow-Methods': 'GET, POST, OPTIONS',
    'Access-Control-Allow-Headers': 'Content-Type',
  });
  res.end(payload);
}

function readJsonBody(req) {
  return new Promise((resolve, reject) => {
    const chunks = [];
    let size = 0;
    req.on('data', (c) => {
      size += c.length;
      if (size > 2 * 1024 * 1024) {
        reject(new Error('Body too large'));
        req.destroy();
        return;
      }
      chunks.push(c);
    });
    req.on('end', () => {
      if (chunks.length === 0) return resolve({});
      try {
        resolve(JSON.parse(Buffer.concat(chunks).toString('utf8')));
      } catch (err) {
        reject(new Error('无效的 JSON 请求体'));
      }
    });
    req.on('error', reject);
  });
}

function renderDashboardHtml(selectedIp) {
  const ips = getLanAddresses();
  const hostIp = selectedIp || getPrimaryLanIp();
  const bridgeUrl = `http://${hostIp}:${PORT}`;
  const pairingPayload = JSON.stringify({ app: 'partradar', host: bridgeUrl });
  const qrSvg = generateQrSvg(pairingPayload, 220);

  const ipOptions = (ips.length ? ips : [{ name: 'Local', address: '127.0.0.1' }])
    .map((item) => {
      const selected = item.address === hostIp ? 'selected' : '';
      return `<option value="${item.address}" ${selected}>${item.address} (${item.name})</option>`;
    })
    .join('');

  return `<!doctype html>
<html lang="zh-CN">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1" />
  <title>PartRadar 立创料盘雷达 · 电脑桥接控制台</title>
  <style>
    :root { --bg: #0f172a; --card: #1e293b; --border: #334155; --text: #f8fafc; --muted: #94a3b8; --accent: #38bdf8; --ok: #22c55e; --warn: #f59e0b; --err: #ef4444; }
    * { box-sizing: border-box; }
    body { margin: 0; font-family: -apple-system, "Microsoft YaHei", sans-serif; background: var(--bg); color: var(--text); padding: 24px; }
    .wrap { max-width: 980px; margin: 0 auto; display: grid; gap: 18px; }
    .header { display: flex; justify-content: space-between; align-items: center; flex-wrap: wrap; gap: 12px; }
    .title { font-size: 22px; font-weight: 700; display: flex; align-items: center; gap: 10px; }
    .badge { padding: 5px 12px; border-radius: 999px; font-size: 13px; font-weight: 600; }
    .badge.ok { background: rgba(34,197,94,0.18); color: #86efac; border: 1px solid rgba(34,197,94,0.4); }
    .badge.off { background: rgba(239,68,68,0.18); color: #fca5a5; border: 1px solid rgba(239,68,68,0.4); }
    .grid { display: grid; grid-template-columns: 300px 1fr; gap: 18px; }
    @media (max-width: 780px) { .grid { grid-template-columns: 1fr; } }
    .card { background: var(--card); border: 1px solid var(--border); border-radius: 14px; padding: 18px; }
    .card h2 { margin: 0 0 12px; font-size: 16px; color: var(--accent); }
    .qr-box { background: #fff; border-radius: 12px; padding: 12px; display: inline-flex; justify-content: center; }
    .center { text-align: center; }
    .url-pill { margin-top: 10px; background: #0b1220; border: 1px solid var(--border); border-radius: 8px; padding: 8px 10px; font-family: Consolas, monospace; font-size: 13px; color: #7dd3fc; word-break: break-all; }
    select, input, button { font-family: inherit; font-size: 14px; border-radius: 8px; border: 1px solid var(--border); }
    select, input { background: #0b1220; color: var(--text); padding: 8px 10px; }
    button { background: var(--accent); color: #082f49; font-weight: 700; padding: 8px 14px; cursor: pointer; border: none; }
    button.secondary { background: #334155; color: var(--text); }
    button:hover { opacity: 0.92; }
    .row { display: flex; gap: 8px; align-items: center; flex-wrap: wrap; }
    .kv { display: grid; grid-template-columns: 110px 1fr; gap: 6px 10px; font-size: 14px; }
    .k { color: var(--muted); }
    .logs { max-height: 280px; overflow-y: auto; font-family: Consolas, monospace; font-size: 12.5px; background: #0b1220; border-radius: 10px; padding: 10px; border: 1px solid var(--border); }
    .log-item { padding: 4px 0; border-bottom: 1px dashed rgba(148,163,184,0.15); }
    .log-item:last-child { border-bottom: none; }
    .lvl-info { color: #86efac; }
    .lvl-warn { color: #fde047; }
    .lvl-error { color: #fca5a5; }
    .tip { font-size: 13px; color: var(--muted); line-height: 1.6; }
  </style>
</head>
<body>
  <div class="wrap">
    <div class="header">
      <div class="title">📡 PartRadar 立创料盘雷达 · 桥接服务</div>
      <div id="edaBadge" class="badge off">未连接嘉立创EDA专业版</div>
    </div>

    <div class="grid">
      <div class="card center">
        <h2>1. 手机扫码一键配对</h2>
        <div class="qr-box">${qrSvg}</div>
        <div class="url-pill">${bridgeUrl}</div>
        <div style="margin-top: 10px; text-align: left;">
          <label class="tip">切换本机局域网网卡（需与手机同 Wi-Fi）：</label>
          <select id="ipSelect" style="width: 100%; margin-top: 4px;" onchange="location.href='/?ip='+encodeURIComponent(this.value)">
            ${ipOptions}
          </select>
        </div>
        <p class="tip" style="margin-top: 10px; text-align: left;">
          打开手机 <b>立创料盘雷达 App</b> → 点击「扫一扫配对码」对准上方二维码即可绑定电脑。
        </p>
      </div>

      <div style="display: grid; gap: 18px;">
        <div class="card">
          <h2>2. 嘉立创EDA专业版连接状态</h2>
          <div class="kv">
            <div class="k">EDA 插件端点</div><div><code>ws://127.0.0.1:${PORT}/eda</code></div>
            <div class="k">当前工程 / PCB</div><div id="projectInfo">-</div>
            <div class="k">PCB 元件统计</div><div id="bomStats">-</div>
            <div class="k">最近高亮结果</div><div id="lastHighlight">-</div>
          </div>
          <div class="row" style="margin-top: 14px;">
            <input id="testCode" placeholder="输入立创编号如 C25804 或位号 R1 测试高亮" style="flex: 1; min-width: 220px;" />
            <button onclick="testHighlight()">测试高亮</button>
            <button class="secondary" onclick="refreshBom()">刷新 BOM</button>
            <button class="secondary" onclick="clearHighlight()">清除高亮</button>
          </div>
        </div>

        <div class="card">
          <h2>3. 实时联动日志</h2>
          <div id="logBox" class="logs">加载中...</div>
        </div>
      </div>
    </div>
  </div>

  <script>
    async function pollStatus() {
      try {
        const res = await fetch('/api/status');
        const data = await res.json();
        const badge = document.getElementById('edaBadge');
        if (data.edaConnected) {
          badge.className = 'badge ok';
          badge.textContent = '已连接嘉立创EDA专业版';
        } else {
          badge.className = 'badge off';
          badge.textContent = '等待嘉立创EDA插件连接...';
        }
        document.getElementById('projectInfo').textContent =
          data.edaConnected ? ((data.projectName || '当前工程') + (data.pcbName ? ' / ' + data.pcbName : '')) : '未连接';
        document.getElementById('bomStats').textContent =
          data.edaConnected ? (data.bomGroupCount + ' 种物料 / 共 ' + data.componentCount + ' 颗元件') : '-';
        if (data.lastHighlight) {
          const lh = data.lastHighlight;
          document.getElementById('lastHighlight').textContent =
            '[' + lh.time + '] ' + (lh.message || ('匹配 ' + lh.matchedCount + ' 颗: ' + (lh.designators || []).join(', ')));
        }
        const logBox = document.getElementById('logBox');
        logBox.innerHTML = (data.logs || []).map(l =>
          '<div class="log-item"><span class="lvl-' + l.level + '">[' + l.time + ']</span> ' +
          l.message.replace(/</g, '&lt;') + '</div>'
        ).join('') || '<div class="tip">暂无日志</div>';
      } catch (e) {}
    }

    async function testHighlight() {
      const val = document.getElementById('testCode').value.trim();
      if (!val) return;
      const body = /^C\\d+$/i.test(val)
        ? { supplierId: val.toUpperCase(), zoom: true }
        : /^[A-Za-z]+\\d+$/.test(val)
          ? { designators: [val.toUpperCase()], zoom: true }
          : { value: val, zoom: true };
      const res = await fetch('/api/highlight', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify(body)
      });
      const json = await res.json();
      if (!json.ok && json.error) alert(json.error);
      pollStatus();
    }

    async function refreshBom() {
      const res = await fetch('/api/bom');
      const json = await res.json();
      if (!json.ok && json.error) alert(json.error);
      pollStatus();
    }

    async function clearHighlight() {
      await fetch('/api/clear-highlight', { method: 'POST' });
      pollStatus();
    }

    pollStatus();
    setInterval(pollStatus, 1500);
  </script>
</body>
</html>`;
}

// ---------------------------------------------------------------------------
// HTTP + WebSocket Server
// ---------------------------------------------------------------------------
const server = http.createServer(async (req, res) => {
  if (req.method === 'OPTIONS') {
    res.writeHead(204, {
      'Access-Control-Allow-Origin': '*',
      'Access-Control-Allow-Methods': 'GET, POST, OPTIONS',
      'Access-Control-Allow-Headers': 'Content-Type',
    });
    res.end();
    return;
  }

  const parsedUrl = new URL(req.url || '/', `http://${req.headers.host || 'localhost'}`);
  const pathname = parsedUrl.pathname;

  try {
    if (req.method === 'GET' && pathname === '/') {
      const selectedIp = parsedUrl.searchParams.get('ip') || '';
      res.writeHead(200, { 'Content-Type': 'text/html; charset=utf-8' });
      res.end(renderDashboardHtml(selectedIp));
      return;
    }

    if (req.method === 'GET' && pathname === '/api/status') {
      sendJson(res, 200, {
        ok: true,
        bridgeVersion: BRIDGE_VERSION,
        hostIp: getPrimaryLanIp(),
        lanAddresses: getLanAddresses(),
        port: PORT,
        edaConnected: Boolean(state.edaClient && !state.edaClient.closed),
        edaVersion: state.edaVersion,
        projectName: state.projectName,
        pcbName: state.pcbName,
        componentCount: state.rawComponents.length,
        bomGroupCount: state.groupedBom.length,
        bomUpdatedAt: state.bomUpdatedAt,
        lastHighlight: state.lastHighlight,
        logs: state.logs,
      });
      return;
    }

    if (req.method === 'GET' && pathname === '/api/bom') {
      if (state.edaClient && !state.edaClient.closed) {
        const result = await sendEdaRpc({ type: 'request_bom' }, 5000);
        sendJson(res, 200, result);
        return;
      }
      if (state.groupedBom.length > 0) {
        sendJson(res, 200, {
          ok: true,
          cached: true,
          projectName: state.projectName,
          pcbName: state.pcbName,
          totalComponents: state.rawComponents.length,
          bom: state.groupedBom,
          updatedAt: state.bomUpdatedAt,
        });
        return;
      }
      sendJson(res, 503, {
        ok: false,
        error: '嘉立创EDA专业版插件未连接，请先在嘉立创EDA点击「立创料盘雷达 -> 连接本地桥接服务」',
      });
      return;
    }

    if (req.method === 'POST' && pathname === '/api/highlight') {
      const body = await readJsonBody(req);
      const supplierId = String(body.supplierId || '').trim().toUpperCase();
      const manufacturerId = String(body.manufacturerId || '').trim();
      const value = String(body.value || '').trim();
      const footprint = String(body.footprint || '').trim();
      const designators = Array.isArray(body.designators) ? body.designators : [];
      const zoom = body.zoom !== false;

      logEvent(
        'info',
        `收到手机高亮请求：${supplierId || manufacturerId || designators.join(',') || value || '未知物料'}`
      );

      const result = await sendEdaRpc({
        type: 'highlight',
        supplierId,
        manufacturerId,
        value,
        footprint,
        designators,
        zoom,
      }, 4500);

      sendJson(res, 200, result);
      return;
    }

    if (req.method === 'POST' && pathname === '/api/clear-highlight') {
      const result = await sendEdaRpc({ type: 'clear_highlight' }, 3000);
      sendJson(res, 200, result);
      return;
    }

    sendJson(res, 404, { ok: false, error: 'Not Found' });
  } catch (err) {
    logEvent('error', err.message);
    sendJson(res, 502, { ok: false, error: err.message });
  }
});

// WebSocket upgrade handler for EasyEDA Pro extension (/eda)
server.on('upgrade', (req, socket) => {
  const key = req.headers['sec-websocket-key'];
  if (!key) {
    socket.destroy();
    return;
  }
  const accept = crypto.createHash('sha1').update(key + WS_GUID).digest('base64');
  socket.write(
    'HTTP/1.1 101 Switching Protocols\r\n' +
    'Upgrade: websocket\r\n' +
    'Connection: Upgrade\r\n' +
    `Sec-WebSocket-Accept: ${accept}\r\n\r\n`
  );

  if (state.edaClient && !state.edaClient.closed) {
    logEvent('warn', '新的嘉立创EDA连接接入，替换旧连接');
    state.edaClient.close();
  }

  const conn = new WsConnection(socket);
  state.edaClient = conn;
  state.edaConnectedAt = Date.now();
  logEvent('info', `嘉立创EDA WebSocket 已建立 (${req.url || '/eda'})`);

  conn.onMessage = handleEdaMessage;
  conn.onClose = () => {
    if (state.edaClient === conn) {
      state.edaClient = null;
      logEvent('warn', '嘉立创EDA WebSocket 已断开');
    }
  };
});

// Periodic WebSocket keepalive
const keepaliveTimer = setInterval(() => {
  if (state.edaClient && !state.edaClient.closed) {
    state.edaClient.ping();
  }
}, 20000);
keepaliveTimer.unref();

server.listen(PORT, HOST, () => {
  const lanIp = getPrimaryLanIp();
  logEvent('info', `PartRadar 桥接服务已启动`);
  console.log('============================================================');
  console.log(`  控制台与配对二维码 : http://127.0.0.1:${PORT}/`);
  console.log(`  手机局域网访问地址 : http://${lanIp}:${PORT}`);
  console.log(`  嘉立创EDA插件 WS  : ws://127.0.0.1:${PORT}/eda`);
  console.log('============================================================');
});
