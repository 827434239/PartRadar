"use strict";
var edaEsbuildExportName = (() => {
/**
 * PartRadar (立创料盘雷达) - EasyEDA Pro Extension
 *
 * Bridges EasyEDA Pro PCB canvas with the local PartRadar PC Bridge
 * (ws://127.0.0.1:18920/eda) so the Android companion app can:
 *   1. Pull the current PCB BOM (with LCSC Supplier IDs, footprints, layers, designators)
 *   2. Scan any component bag QR code and immediately highlight & zoom all solder positions
 */

const WS_ID = 'partradar_local_bridge';
const DEFAULT_WS_URL = 'ws://127.0.0.1:18920/eda';

let isConnected = false;
let lastComponentCount = 0;

function notify(content, type = 'info') {
  try {
    if (eda && eda.sys_Message && typeof eda.sys_Message.showToastMessage === 'function') {
      eda.sys_Message.showToastMessage(content, type);
      return;
    }
    if (eda && eda.sys_Message && typeof eda.sys_Message.open === 'function') {
      eda.sys_Message.open({ content, type });
      return;
    }
  } catch (_) {}
  try {
    console.log('[PartRadar]', content);
  } catch (_) {}
}

function safeCall(obj, fnName, ...args) {
  try {
    if (obj && typeof obj[fnName] === 'function') {
      return obj[fnName](...args);
    }
  } catch (_) {}
  return undefined;
}

function extractLcscCode(text) {
  if (!text) return '';
  const m = String(text).toUpperCase().match(/\b(C\d{4,})\b/);
  return m ? m[1] : '';
}

function normalizeLayerName(layerVal) {
  if (layerVal === undefined || layerVal === null) return 'TOP';
  const s = String(layerVal).toLowerCase();
  if (s === '2' || s.includes('bot') || s.includes('底')) return 'BOTTOM';
  return 'TOP';
}

function normalizeValueText(v) {
  return String(v || '')
    .trim()
    .toLowerCase()
    .replace(/ω|ohm|ohms/g, '')
    .replace(/\s+/g, '');
}

function normalizeFootprintText(fp) {
  const s = String(fp || '').trim().toUpperCase();
  const smd = s.match(/(0201|0402|0603|0805|1206|1210|2512|SOT-?23|SOT-?223|SOP-?\d+|SOIC-?\d+|TSSOP-?\d+|QFN-?\d+|LQFP-?\d+|TO-?252|TO-?220|SMA|SMB|SMC)/);
  return smd ? smd[1].replace('-', '') : s.replace(/[^A-Z0-9]/g, '');
}

function readComponentMeta(comp) {
  const primitiveId =
    safeCall(comp, 'getState_PrimitiveId') ??
    comp.primitiveId ??
    '';

  const designator = String(
    safeCall(comp, 'getState_Designator') ??
    comp.designator ??
    ''
  ).trim();

  const otherProp = safeCall(comp, 'getState_OtherProperty') || {};
  const supplierFromGetter =
    safeCall(comp, 'getState_SupplierId') ??
    safeCall(comp, 'getState_SupplierPart') ??
    '';
  const supplierFromOther =
    otherProp['Supplier Part'] ??
    otherProp['LCSC Part'] ??
    otherProp['立创商城编号'] ??
    otherProp['LCSC'] ??
    otherProp['SupplierId'] ??
    otherProp['supplierId'] ??
    '';
  const supplierId = (
    extractLcscCode(supplierFromGetter) ||
    extractLcscCode(supplierFromOther) ||
    String(supplierFromGetter || supplierFromOther || '').trim().toUpperCase()
  );

  const manufacturerId = String(
    safeCall(comp, 'getState_ManufacturerId') ??
    otherProp['Manufacturer Part'] ??
    otherProp['型号'] ??
    otherProp['MPN'] ??
    ''
  ).trim();

  const value = String(
    safeCall(comp, 'getState_Value') ??
    otherProp['Value'] ??
    otherProp['值'] ??
    safeCall(comp, 'getState_Name') ??
    manufacturerId ??
    ''
  ).trim();

  const footprintRaw =
    safeCall(comp, 'getState_Footprint') ??
    otherProp['Footprint'] ??
    otherProp['封装'] ??
    '';
  const footprint = typeof footprintRaw === 'object' && footprintRaw !== null
    ? String(footprintRaw.name || footprintRaw.title || '')
    : String(footprintRaw || '');

  const layer = normalizeLayerName(safeCall(comp, 'getState_Layer'));
  const x = Number(safeCall(comp, 'getState_X') ?? 0);
  const y = Number(safeCall(comp, 'getState_Y') ?? 0);

  return {
    primitiveId,
    designator,
    supplierId,
    manufacturerId,
    value,
    footprint: footprint.trim(),
    layer,
    x,
    y,
  };
}

async function getCurrentDocNames() {
  let projectName = '当前嘉立创工程';
  let pcbName = '';
  try {
    if (eda.dmt_Project && typeof eda.dmt_Project.getCurrentProjectInfo === 'function') {
      const info = await eda.dmt_Project.getCurrentProjectInfo();
      if (info && (info.friendlyName || info.name)) {
        projectName = info.friendlyName || info.name;
      }
    }
  } catch (_) {}
  try {
    if (eda.dmt_Pcb && typeof eda.dmt_Pcb.getCurrentPcbInfo === 'function') {
      const pcb = await eda.dmt_Pcb.getCurrentPcbInfo();
      if (pcb && (pcb.name || pcb.friendlyName)) {
        pcbName = pcb.name || pcb.friendlyName;
      }
    }
  } catch (_) {}
  return { projectName, pcbName };
}

async function collectAllPcbComponents() {
  if (!eda || !eda.pcb_PrimitiveComponent || typeof eda.pcb_PrimitiveComponent.getAll !== 'function') {
    throw new Error('当前未处于 PCB 编辑界面，请先打开 PCB 文档');
  }
  const rawList = await eda.pcb_PrimitiveComponent.getAll();
  const list = Array.isArray(rawList) ? rawList : [];
  const items = list.map(readComponentMeta).filter((item) => item.primitiveId && item.designator);
  lastComponentCount = items.length;
  return items;
}

function sendWs(payload) {
  try {
    eda.sys_WebSocket.send(WS_ID, JSON.stringify(payload));
    return true;
  } catch (err) {
    isConnected = false;
    notify('向桥接服务发送消息失败：' + (err && err.message ? err.message : String(err)), 'error');
    return false;
  }
}

async function handleRequestBom(requestId) {
  try {
    const [{ projectName, pcbName }, components] = await Promise.all([
      getCurrentDocNames(),
      collectAllPcbComponents(),
    ]);
    sendWs({
      type: 'bom_snapshot',
      requestId,
      projectName,
      pcbName,
      components,
    });
  } catch (err) {
    sendWs({
      type: 'bom_snapshot',
      requestId,
      projectName: '',
      pcbName: '',
      components: [],
      error: err && err.message ? err.message : String(err),
    });
  }
}

async function handleHighlight(msg) {
  const requestId = msg.requestId;
  const targetSupplier = String(msg.supplierId || '').trim().toUpperCase();
  const targetMpn = String(msg.manufacturerId || '').trim().toUpperCase();
  const targetValue = normalizeValueText(msg.value || '');
  const targetFp = normalizeFootprintText(msg.footprint || '');
  const targetDesignators = Array.isArray(msg.designators)
    ? msg.designators.map((d) => String(d).trim().toUpperCase()).filter(Boolean)
    : [];

  try {
    const components = await collectAllPcbComponents();
    let matched = [];
    let matchMode = '';

    if (targetDesignators.length > 0) {
      const set = new Set(targetDesignators);
      matched = components.filter((c) => set.has(c.designator.toUpperCase()));
      matchMode = '位号匹配';
    }
    if (matched.length === 0 && targetSupplier) {
      matched = components.filter((c) => c.supplierId.toUpperCase() === targetSupplier);
      matchMode = '立创编号匹配';
    }
    if (matched.length === 0 && targetMpn) {
      matched = components.filter(
        (c) =>
          c.manufacturerId.toUpperCase() === targetMpn ||
          c.value.toUpperCase() === targetMpn
      );
      matchMode = '型号匹配';
    }
    if (matched.length === 0 && targetValue) {
      matched = components.filter((c) => {
        const valOk = normalizeValueText(c.value) === targetValue;
        if (!valOk) return false;
        if (!targetFp) return true;
        return normalizeFootprintText(c.footprint) === targetFp;
      });
      matchMode = '参数匹配';
    }

    // Clear previous selection
    try {
      if (eda.pcb_SelectControl && typeof eda.pcb_SelectControl.clearSelected === 'function') {
        await eda.pcb_SelectControl.clearSelected();
      }
    } catch (_) {}

    if (matched.length === 0) {
      const label = targetSupplier || targetMpn || targetDesignators.join(',') || msg.value || '未知料号';
      const notFoundMsg = `当前 PCB 未找到物料：${label}`;
      notify('【料盘雷达】' + notFoundMsg, 'warn');
      sendWs({
        type: 'highlight_result',
        requestId,
        ok: true,
        supplierId: targetSupplier,
        manufacturerId: targetMpn,
        matchedCount: 0,
        designators: [],
        topDesignators: [],
        bottomDesignators: [],
        message: notFoundMsg,
      });
      return;
    }

    const naturalSort = (a, b) => a.localeCompare(b, undefined, { numeric: true, sensitivity: 'base' });
    const ids = matched.map((c) => c.primitiveId);
    const topDesignators = matched.filter((c) => c.layer !== 'BOTTOM').map((c) => c.designator).sort(naturalSort);
    const bottomDesignators = matched.filter((c) => c.layer === 'BOTTOM').map((c) => c.designator).sort(naturalSort);
    const allDesignators = matched.map((c) => c.designator).sort(naturalSort);

    // Highlight / Select primitives in PCB canvas
    if (eda.pcb_SelectControl && typeof eda.pcb_SelectControl.doSelectPrimitives === 'function') {
      await eda.pcb_SelectControl.doSelectPrimitives(ids);
    }

    // Auto-zoom viewport to selected primitives
    if (msg.zoom !== false) {
      try {
        if (eda.dmt_EditorControl && typeof eda.dmt_EditorControl.zoomToSelectedPrimitives === 'function') {
          await eda.dmt_EditorControl.zoomToSelectedPrimitives();
        }
      } catch (_) {}
    }

    const partsSummary = [];
    if (topDesignators.length > 0) partsSummary.push(`顶层(${topDesignators.length}): ${topDesignators.join(', ')}`);
    if (bottomDesignators.length > 0) partsSummary.push(`底层(${bottomDesignators.length}): ${bottomDesignators.join(', ')}`);
    const label = targetSupplier || targetMpn || msg.value || allDesignators[0];
    const summaryMsg = `${label}（${matchMode}）共 ${matched.length} 颗 ｜ ${partsSummary.join(' ｜ ')}`;

    notify('【料盘雷达】' + summaryMsg, 'info');

    sendWs({
      type: 'highlight_result',
      requestId,
      ok: true,
      supplierId: targetSupplier || matched[0].supplierId,
      manufacturerId: targetMpn || matched[0].manufacturerId,
      matchedCount: matched.length,
      designators: allDesignators,
      topDesignators,
      bottomDesignators,
      message: summaryMsg,
    });
  } catch (err) {
    const errMsg = err && err.message ? err.message : String(err);
    notify('【料盘雷达】高亮失败：' + errMsg, 'error');
    sendWs({
      type: 'highlight_result',
      requestId,
      ok: false,
      matchedCount: 0,
      designators: [],
      topDesignators: [],
      bottomDesignators: [],
      message: errMsg,
    });
  }
}

async function handleClearHighlight(requestId) {
  try {
    if (eda.pcb_SelectControl && typeof eda.pcb_SelectControl.clearSelected === 'function') {
      await eda.pcb_SelectControl.clearSelected();
    }
    if (requestId) {
      sendWs({ type: 'clear_result', requestId, ok: true });
    }
    notify('【料盘雷达】已清除高亮选中', 'info');
  } catch (err) {
    if (requestId) {
      sendWs({ type: 'clear_result', requestId, ok: false, message: String(err) });
    }
  }
}

async function onWsMessage(event) {
  try {
    const raw = event && event.data !== undefined ? event.data : event;
    const msg = typeof raw === 'string' ? JSON.parse(raw) : raw;
    if (!msg || !msg.type) return;

    if (msg.type === 'request_bom') {
      await handleRequestBom(msg.requestId);
    } else if (msg.type === 'highlight') {
      await handleHighlight(msg);
    } else if (msg.type === 'clear_highlight') {
      await handleClearHighlight(msg.requestId);
    } else if (msg.type === 'ping') {
      sendWs({ type: 'pong' });
    }
  } catch (err) {
    console.error('[PartRadar] Failed to handle WS message:', err);
  }
}

async function onWsConnected() {
  isConnected = true;
  let projectName = '当前嘉立创工程';
  let pcbName = '';
  let components = [];
  try {
    const names = await getCurrentDocNames();
    projectName = names.projectName;
    pcbName = names.pcbName;
    components = await collectAllPcbComponents();
  } catch (_) {
    // May be connected from Home/SCH before opening PCB
  }
  sendWs({
    type: 'hello',
    edaVersion: (eda && eda.sys_Environment && eda.sys_Environment.getEditorCurrentVersion)
      ? eda.sys_Environment.getEditorCurrentVersion()
      : 'EasyEDA Pro',
    projectName,
    pcbName,
    components,
  });
  notify(`【料盘雷达】已连接本地桥接服务（读取到 ${components.length} 颗 PCB 元件）`, 'info');
}

// ---------------------------------------------------------------------------
// Exported Extension Entry Functions (bound to extension.json registerFn)
// ---------------------------------------------------------------------------
function activate() {
  // No-op on activation so user explicitly connects after enabling external interaction permission
}

function connectBridge() {
  try {
    if (!eda || !eda.sys_WebSocket || typeof eda.sys_WebSocket.register !== 'function') {
      notify('当前嘉立创EDA版本不支持 sys_WebSocket API', 'error');
      return;
    }
    try {
      if (typeof eda.sys_WebSocket.close === 'function') {
        eda.sys_WebSocket.close(WS_ID);
      }
    } catch (_) {}

    eda.sys_WebSocket.register(WS_ID, DEFAULT_WS_URL, onWsMessage, onWsConnected);
    notify('【料盘雷达】正在连接本地桥接服务 (127.0.0.1:18920)...', 'info');
  } catch (err) {
    const msg = err && err.message ? err.message : String(err);
    notify(
      '连接失败：请确认已启动电脑桥接服务，并在「设置 -> 扩展管理器 -> 立创料盘雷达 -> 配置」中勾选【允许外部交互】。详情：' + msg,
      'error'
    );
  }
}

async function syncBomNow() {
  if (!isConnected) {
    connectBridge();
    return;
  }
  try {
    const [{ projectName, pcbName }, components] = await Promise.all([
      getCurrentDocNames(),
      collectAllPcbComponents(),
    ]);
    sendWs({
      type: 'bom_snapshot',
      projectName,
      pcbName,
      components,
    });
    notify(`【料盘雷达】已同步 ${components.length} 颗元件到电脑桥接服务`, 'info');
  } catch (err) {
    notify('同步 BOM 失败：' + (err && err.message ? err.message : String(err)), 'error');
  }
}

async function clearHighlight() {
  await handleClearHighlight(null);
}

function disconnectBridge() {
  try {
    if (eda && eda.sys_WebSocket && typeof eda.sys_WebSocket.close === 'function') {
      eda.sys_WebSocket.close(WS_ID);
    }
  } catch (_) {}
  isConnected = false;
  notify('【料盘雷达】已断开本地桥接连接', 'info');
}

function showStatus() {
  const statusText = isConnected
    ? `状态：已连接 (${DEFAULT_WS_URL})，最近同步元件数：${lastComponentCount} 颗。`
    : `状态：未连接。请先运行 pc-bridge\\start-bridge.bat，确保已在扩展配置勾选「允许外部交互」，再点击「连接电脑桥接服务」。`;
  notify('【立创料盘雷达】' + statusText, 'info');
}
return {
  activate,
  connectBridge,
  syncBomNow,
  clearHighlight,
  disconnectBridge,
  showStatus
};
})();
