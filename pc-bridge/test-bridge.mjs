import assert from 'assert';
import fs from 'fs';
import path from 'path';
import vm from 'vm';
import { spawn } from 'child_process';
import { fileURLToPath } from 'url';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const TEST_PORT = 18999;
const BASE_URL = `http://127.0.0.1:${TEST_PORT}`;

// Start pc-bridge server on a dedicated test port
const serverProc = spawn(process.execPath, [path.join(__dirname, 'server.js')], {
  env: { ...process.env, PARTRADAR_PORT: String(TEST_PORT), PARTRADAR_HOST: '127.0.0.1' },
  stdio: ['ignore', 'pipe', 'pipe'],
});

async function waitForServer(timeoutMs = 5000) {
  const start = Date.now();
  while (Date.now() - start < timeoutMs) {
    try {
      const res = await fetch(`${BASE_URL}/api/status`);
      if (res.ok) return;
    } catch (_) {}
    await new Promise((r) => setTimeout(r, 150));
  }
  throw new Error('Bridge server failed to start in time');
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
    getState_X: () => 100,
    getState_Y: () => 200,
    getState_OtherProperty: () => ({}),
  };
}

try {
  await waitForServer();
  console.log('[test] Bridge server started on port', TEST_PORT);

  // 1. Check dashboard HTML & inline SVG QR code
  const html = await (await fetch(`${BASE_URL}/`)).text();
  assert(html.includes('<svg'), 'Dashboard should include inline pairing QR SVG');
  assert(html.includes('PartRadar'), 'Dashboard should render title');

  // 2. Load compiled EasyEDA Pro IIFE bundle (dist/index.js) inside a mock EDA host
  const distCode = fs.readFileSync(
    path.join(__dirname, '..', 'lceda-extension', 'dist', 'index.js'),
    'utf8'
  );

  let selectedPrimitives = [];
  let zoomCalled = false;
  let clearCalled = false;
  const wsSockets = new Map();

  const mockComponents = [
    makeMockComponent({ id: 'p1', designator: 'R1', supplierId: 'C25804', mpn: '0603WAF1002T5E', value: '10k', footprint: 'R0603', layer: 'TOP' }),
    makeMockComponent({ id: 'p2', designator: 'R4', supplierId: 'C25804', mpn: '0603WAF1002T5E', value: '10k', footprint: 'R0603', layer: 'TOP' }),
    makeMockComponent({ id: 'p3', designator: 'R7', supplierId: 'C25804', mpn: '0603WAF1002T5E', value: '10k', footprint: 'R0603', layer: 'TOP' }),
    makeMockComponent({ id: 'p4', designator: 'R12', supplierId: 'C25804', mpn: '0603WAF1002T5E', value: '10k', footprint: 'R0603', layer: 'BOTTOM' }),
    makeMockComponent({ id: 'p5', designator: 'C1', supplierId: 'C14663', mpn: 'CL10B104KB8NNNC', value: '100nF', footprint: 'C0603', layer: 'TOP' }),
    makeMockComponent({ id: 'p6', designator: 'C2', supplierId: 'C14663', mpn: 'CL10B104KB8NNNC', value: '100nF', footprint: 'C0603', layer: 'TOP' }),
  ];

  let wsConnectedResolve;
  const wsConnectedPromise = new Promise((r) => (wsConnectedResolve = r));

  const mockEda = {
    sys_Message: { showToastMessage: () => {} },
    sys_Environment: { getEditorCurrentVersion: () => '2.2.40-test' },
    dmt_Project: { getCurrentProjectInfo: async () => ({ friendlyName: 'ESP32_Demo_Board' }) },
    dmt_Pcb: { getCurrentPcbInfo: async () => ({ name: 'PCB1' }) },
    pcb_PrimitiveComponent: { getAll: async () => mockComponents },
    pcb_SelectControl: {
      clearSelected: async () => {
        clearCalled = true;
        selectedPrimitives = [];
      },
      doSelectPrimitives: async (ids) => {
        selectedPrimitives = ids;
      },
    },
    dmt_EditorControl: {
      zoomToSelectedPrimitives: async () => {
        zoomCalled = true;
      },
    },
    sys_WebSocket: {
      register: (id, uri, onMsg, onOpen) => {
        // Redirect default 18920 to test port
        const targetUri = uri.replace('18920', String(TEST_PORT));
        const ws = new WebSocket(targetUri);
        wsSockets.set(id, ws);
        ws.addEventListener('open', async () => {
          if (onOpen) await onOpen();
          wsConnectedResolve();
        });
        ws.addEventListener('message', (ev) => {
          if (onMsg) onMsg({ data: ev.data });
        });
      },
      send: (id, data) => {
        wsSockets.get(id).send(data);
      },
      close: (id) => {
        const ws = wsSockets.get(id);
        if (ws) ws.close();
        wsSockets.delete(id);
      },
    },
  };

  const sandbox = { eda: mockEda, console, setTimeout, clearTimeout };
  vm.createContext(sandbox);
  vm.runInContext(distCode, sandbox);
  assert(sandbox.edaEsbuildExportName, 'IIFE must expose edaEsbuildExportName');
  assert(typeof sandbox.edaEsbuildExportName.connectBridge === 'function', 'connectBridge must be exported');

  // Connect extension -> bridge
  sandbox.edaEsbuildExportName.connectBridge();
  await wsConnectedPromise;
  await new Promise((r) => setTimeout(r, 200));

  // 3. Check /api/status shows EDA connected
  const status = await (await fetch(`${BASE_URL}/api/status`)).json();
  assert.strictEqual(status.edaConnected, true, 'EDA should be connected');
  assert.strictEqual(status.projectName, 'ESP32_Demo_Board');
  assert.strictEqual(status.componentCount, 6);
  console.log('[test] /api/status OK');

  // 4. Check /api/bom returns grouped BOM with top/bottom layers
  const bomResp = await (await fetch(`${BASE_URL}/api/bom`)).json();
  assert.strictEqual(bomResp.ok, true);
  assert.strictEqual(bomResp.bom.length, 2);
  const resGroup = bomResp.bom.find((g) => g.supplierId === 'C25804');
  assert.deepStrictEqual(resGroup.topDesignators, ['R1', 'R4', 'R7']);
  assert.deepStrictEqual(resGroup.bottomDesignators, ['R12']);
  console.log('[test] /api/bom OK');

  // 5. Simulate phone scanning C25804 bag -> POST /api/highlight
  const hlResp = await (
    await fetch(`${BASE_URL}/api/highlight`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ supplierId: 'C25804', zoom: true }),
    })
  ).json();

  assert.strictEqual(hlResp.ok, true);
  assert.strictEqual(hlResp.matchedCount, 4);
  assert.deepStrictEqual(hlResp.topDesignators, ['R1', 'R4', 'R7']);
  assert.deepStrictEqual(hlResp.bottomDesignators, ['R12']);
  assert.deepStrictEqual(selectedPrimitives, ['p1', 'p2', 'p3', 'p4']);
  assert.strictEqual(zoomCalled, true);
  console.log('[test] POST /api/highlight OK ->', hlResp.message);

  // 6. Simulate scanning a component NOT in this PCB
  const missResp = await (
    await fetch(`${BASE_URL}/api/highlight`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ supplierId: 'C999999', zoom: true }),
    })
  ).json();
  assert.strictEqual(missResp.matchedCount, 0);
  console.log('[test] Missing part highlight handling OK');

  // 7. Clear highlight
  clearCalled = false;
  const clearResp = await (await fetch(`${BASE_URL}/api/clear-highlight`, { method: 'POST' })).json();
  assert.strictEqual(clearResp.ok, true);
  assert.strictEqual(clearCalled, true);
  console.log('[test] POST /api/clear-highlight OK');

  sandbox.edaEsbuildExportName.disconnectBridge();
  console.log('\nALL BRIDGE + EASYEDA EXTENSION E2E TESTS PASSED!');
} finally {
  serverProc.kill();
}
