import assert from 'assert';
import fs from 'fs';
import path from 'path';
import vm from 'vm';
import { spawn } from 'child_process';
import { fileURLToPath } from 'url';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const TEST_PORT = 18998;
const BASE_URL = `http://127.0.0.1:${TEST_PORT}`;
const EXE_PATH = path.join(__dirname, '..', 'release', 'PartRadar-Bridge.exe');

const stat = fs.statSync(EXE_PATH);
console.log(`[test-exe] Binary size: ${(stat.size / 1024).toFixed(1)} KB`);

const proc = spawn(EXE_PATH, ['--no-browser', '--port', String(TEST_PORT)], {
  stdio: ['ignore', 'pipe', 'pipe'],
});
proc.stdout.on('data', (d) => process.stdout.write('[exe] ' + d));
proc.stderr.on('data', (d) => process.stderr.write('[exe-err] ' + d));

async function waitUp(timeoutMs = 6000) {
  const start = Date.now();
  while (Date.now() - start < timeoutMs) {
    try {
      const r = await fetch(`${BASE_URL}/api/status`);
      if (r.ok) return;
    } catch (_) {}
    await new Promise((r) => setTimeout(r, 150));
  }
  throw new Error('PartRadar-Bridge.exe failed to start');
}

function makeMockComponent({ id, designator, supplierId, mpn, value, footprint, layer }) {
  return {
    getState_PrimitiveId: () => id,
    getState_Designator: () => designator,
    getState_SupplierId: () => supplierId,
    getState_ManufacturerId: () => mpn,
    getState_Value: () => value,
    getState_Footprint: () => footprint,
    getState_Layer: () => layer,
    getState_X: () => 0,
    getState_Y: () => 0,
    getState_OtherProperty: () => ({}),
  };
}

try {
  await waitUp();

  // 1. Dashboard & inline SVG QR + download link
  const html = await (await fetch(`${BASE_URL}/`)).text();
  assert(html.includes('<svg'), 'Dashboard must embed QR SVG');
  assert(html.includes('/download/lceda-part-radar.eext'), 'Dashboard must offer embedded .eext download');

  // 2. Download embedded .eext and verify byte-for-byte match
  const dlBuf = Buffer.from(await (await fetch(`${BASE_URL}/download/lceda-part-radar.eext`)).arrayBuffer());
  const origBuf = fs.readFileSync(path.join(__dirname, '..', 'lceda-extension', 'lceda-part-radar.eext'));
  assert(dlBuf.equals(origBuf), 'Downloaded .eext must match original byte-for-byte');
  console.log('[test-exe] Embedded .eext download verified (' + dlBuf.length + ' bytes)');

  // 3. Connect real EasyEDA Pro extension bundle via WebSocket
  const distCode = fs.readFileSync(
    path.join(__dirname, '..', 'lceda-extension', 'dist', 'index.js'),
    'utf8'
  );
  let selectedIds = [];
  let zoomCalled = false;
  const wsMap = new Map();
  let wsReadyResolve;
  const wsReady = new Promise((r) => (wsReadyResolve = r));

  const mockComponents = [
    makeMockComponent({ id: 'p1', designator: 'Q2', supplierId: 'C2146', mpn: 'AO3400A', value: 'AO3400A', footprint: 'SOT-23', layer: 'TOP' }),
    makeMockComponent({ id: 'p2', designator: 'Q3', supplierId: 'C2146', mpn: 'AO3400A', value: 'AO3400A', footprint: 'SOT-23', layer: 'TOP' }),
    makeMockComponent({ id: 'p3', designator: 'Q4', supplierId: 'C2146', mpn: 'AO3400A', value: 'AO3400A', footprint: 'SOT-23', layer: 'BOTTOM' }),
  ];

  const mockEda = {
    sys_Message: { showToastMessage: () => {} },
    sys_Environment: { getEditorCurrentVersion: () => '4.1.105' },
    dmt_Project: { getCurrentProjectInfo: async () => ({ friendlyName: 'OpenSource_Board' }) },
    dmt_Pcb: { getCurrentPcbInfo: async () => ({ name: 'MainPCB' }) },
    pcb_PrimitiveComponent: { getAll: async () => mockComponents },
    pcb_SelectControl: {
      clearSelected: async () => { selectedIds = []; },
      doSelectPrimitives: async (ids) => { selectedIds = ids; },
    },
    dmt_EditorControl: {
      zoomToSelectedPrimitives: async () => { zoomCalled = true; },
    },
    sys_WebSocket: {
      register: (id, uri, onMsg, onOpen) => {
        const ws = new WebSocket(uri.replace('18920', String(TEST_PORT)));
        wsMap.set(id, ws);
        ws.addEventListener('open', async () => {
          if (onOpen) await onOpen();
          wsReadyResolve();
        });
        ws.addEventListener('message', (ev) => {
          if (onMsg) onMsg({ data: ev.data });
        });
      },
      send: (id, data) => wsMap.get(id).send(data),
      close: (id) => { const w = wsMap.get(id); if (w) w.close(); wsMap.delete(id); },
    },
  };

  const sandbox = { eda: mockEda, console, setTimeout, clearTimeout };
  vm.createContext(sandbox);
  vm.runInContext(distCode, sandbox);
  sandbox.edaEsbuildExportName.connectBridge();
  await wsReady;
  await new Promise((r) => setTimeout(r, 250));

  const status = await (await fetch(`${BASE_URL}/api/status`)).json();
  assert.strictEqual(status.edaConnected, true);
  assert.strictEqual(status.projectName, 'OpenSource_Board');
  assert.strictEqual(status.componentCount, 3);
  console.log('[test-exe] /api/status OK');

  const bom = await (await fetch(`${BASE_URL}/api/bom`)).json();
  assert.strictEqual(bom.ok, true);
  assert.strictEqual(bom.bom.length, 1);
  assert.deepStrictEqual(bom.bom[0].topDesignators, ['Q2', 'Q3']);
  assert.deepStrictEqual(bom.bom[0].bottomDesignators, ['Q4']);
  console.log('[test-exe] /api/bom OK');

  const hl = await (
    await fetch(`${BASE_URL}/api/highlight`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ supplierId: 'C2146', zoom: true }),
    })
  ).json();
  assert.strictEqual(hl.ok, true);
  assert.strictEqual(hl.matchedCount, 3);
  assert.deepStrictEqual(selectedIds, ['p1', 'p2', 'p3']);
  assert.strictEqual(zoomCalled, true);
  console.log('[test-exe] /api/highlight OK ->', hl.message);

  sandbox.edaEsbuildExportName.disconnectBridge();
  console.log('\nALL NATIVE EXE E2E TESTS PASSED!');
} finally {
  proc.kill();
}
