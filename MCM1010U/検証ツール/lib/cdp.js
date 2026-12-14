'use strict';
/**
 * Chrome DevTools Protocol の最小クライアント（追加のパッケージ不要。Node 22 以降の標準 WebSocket を使う）。
 * 画面の検証用。ブラウザは専用の一時プロファイルで起動し、利用者の Chrome には触れない。
 */
const { spawn } = require('child_process');
const fs = require('fs');
const os = require('os');
const path = require('path');

const CHROME_CANDIDATES = [
  'C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe',
  'C:\\Program Files (x86)\\Microsoft\\Edge\\Application\\msedge.exe',
];

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

async function launchBrowser({ port = 9333, headless = true, width = 1600, height = 1000 } = {}) {
  const exe = CHROME_CANDIDATES.find((p) => fs.existsSync(p));
  if (!exe) throw new Error('Chrome / Edge が見つかりません');
  const profile = fs.mkdtempSync(path.join(os.tmpdir(), 'mcm-verify-'));
  const args = [
    `--remote-debugging-port=${port}`,
    `--user-data-dir=${profile}`,
    '--no-first-run', '--no-default-browser-check', '--disable-extensions',
    `--window-size=${width},${height}`, '--lang=ja-JP',
  ];
  if (headless) args.push('--headless=new');
  args.push('about:blank');
  const proc = spawn(exe, args, { stdio: 'ignore', detached: false });
  // DevTools の待ち受けを待つ
  for (let i = 0; i < 60; i++) {
    try {
      const res = await fetch(`http://127.0.0.1:${port}/json/version`);
      if (res.ok) return { proc, port, profile, exe };
    } catch (e) { /* まだ起動中 */ }
    await sleep(500);
  }
  proc.kill();
  throw new Error('ブラウザの DevTools に接続できません');
}

async function closeBrowser(b) {
  try { b.proc.kill(); } catch (e) { /* ignore */ }
  await sleep(500);
  try { fs.rmSync(b.profile, { recursive: true, force: true }); } catch (e) { /* 使用中なら残す */ }
}

/** 1つのタブ（ページ）への接続 */
class Page {
  constructor(ws) {
    this.ws = ws; this.id = 0; this.pending = new Map(); this.events = [];
    this.dialogs = []; // window.alert/confirm など（画面独自のダイアログは DOM で見る）
    ws.addEventListener('message', (ev) => {
      const msg = JSON.parse(ev.data);
      if (msg.id && this.pending.has(msg.id)) {
        const { resolve, reject } = this.pending.get(msg.id);
        this.pending.delete(msg.id);
        if (msg.error) reject(new Error(msg.error.message)); else resolve(msg.result);
      } else if (msg.method) {
        this.events.push(msg);
        if (msg.method === 'Page.javascriptDialogOpening') {
          // ブラウザ既定のダイアログ（離脱確認など）は記録してから閉じる（OK）。記録は通番818の判定に使う
          this.dialogs.push(msg.params);
          this.send('Page.handleJavaScriptDialog', { accept: true }).catch(() => {});
        }
      }
    });
  }

  send(method, params = {}) {
    const id = ++this.id;
    this.ws.send(JSON.stringify({ id, method, params }));
    return new Promise((resolve, reject) => {
      this.pending.set(id, { resolve, reject });
      setTimeout(() => {
        if (this.pending.has(id)) { this.pending.delete(id); reject(new Error(`CDP timeout: ${method}`)); }
      }, 60000);
    });
  }

  /** ブラウザ文脈で式を評価して値を返す（Promise は待つ） */
  async eval(expr) {
    const r = await this.send('Runtime.evaluate', { expression: expr, awaitPromise: true, returnByValue: true });
    if (r.exceptionDetails) throw new Error('eval: ' + (r.exceptionDetails.exception && r.exceptionDetails.exception.description || r.exceptionDetails.text));
    return r.result.value;
  }

  async goto(url) {
    await this.send('Page.navigate', { url });
    await this.waitFor('document.readyState === "complete"', 30000);
    await sleep(800);
  }

  async waitFor(expr, timeout = 15000) {
    const end = Date.now() + timeout;
    while (Date.now() < end) {
      try { if (await this.eval(`!!(${expr})`)) return true; } catch (e) { /* 遷移中 */ }
      await sleep(200);
    }
    throw new Error('waitFor timeout: ' + expr);
  }

  /** 要素の中央を実際のマウス操作で押す（画面の click/mousedown/focus の処理をそのまま通す） */
  async click(selector, { button = 'left' } = {}) {
    const box = await this.eval(`(function(){var el=document.querySelector(${JSON.stringify(selector)});
      if(!el) return null; el.scrollIntoView({block:'center',inline:'nearest'});
      var r=el.getBoundingClientRect(); return {x:r.left+r.width/2,y:r.top+r.height/2};})()`);
    if (!box) throw new Error('要素が見つかりません: ' + selector);
    await sleep(100);
    for (const type of ['mouseMoved', 'mousePressed', 'mouseReleased']) {
      await this.send('Input.dispatchMouseEvent', { type, x: box.x, y: box.y, button, clickCount: 1 });
    }
    await sleep(350);
  }

  /** キー操作（Escape / Tab / Enter など）。shift=true で Shift 併用 */
  async key(key, { shift = false } = {}) {
    const codes = { Escape: 27, Tab: 9, Enter: 13, ArrowDown: 40, ArrowUp: 38, F2: 113, Delete: 46, Backspace: 8 };
    const base = { key, code: key, windowsVirtualKeyCode: codes[key] || 0, modifiers: shift ? 8 : 0 };
    await this.send('Input.dispatchKeyEvent', Object.assign({ type: 'rawKeyDown' }, base));
    await this.send('Input.dispatchKeyEvent', Object.assign({ type: 'keyUp' }, base));
    await sleep(250);
  }

  /** 文字の入力（IME を通さず、利用者の入力と同じ beforeinput/input を起こす） */
  async type(text) {
    await this.send('Input.insertText', { text });
    await sleep(250);
  }

  async screenshot(file) {
    const r = await this.send('Page.captureScreenshot', { format: 'png', captureBeyondViewport: false });
    fs.writeFileSync(file, Buffer.from(r.data, 'base64'));
  }

  close() { try { this.ws.close(); } catch (e) { /* ignore */ } }
}

/** 新しいタブ（＝別のブラウザ文脈も可）を開いて接続する */
async function newPage(b, { isolated = false, width = 1600, height = 1000 } = {}) {
  let targetId;
  const ver = await (await fetch(`http://127.0.0.1:${b.port}/json/version`)).json();
  const browserWs = new WebSocket(ver.webSocketDebuggerUrl);
  await new Promise((r, j) => { browserWs.onopen = r; browserWs.onerror = j; });
  const bpage = new Page(browserWs);
  let ctx;
  if (isolated) {
    // Cookie を共有しない別の文脈（別の利用者・別の PC 相当）
    ctx = (await bpage.send('Target.createBrowserContext', {})).browserContextId;
  }
  targetId = (await bpage.send('Target.createTarget', Object.assign({ url: 'about:blank' }, ctx ? { browserContextId: ctx } : {}))).targetId;
  bpage.close();
  const list = await (await fetch(`http://127.0.0.1:${b.port}/json/list`)).json();
  const t = list.find((x) => x.id === targetId);
  const ws = new WebSocket(t.webSocketDebuggerUrl);
  await new Promise((r, j) => { ws.onopen = r; ws.onerror = j; });
  const p = new Page(ws);
  await p.send('Page.enable');
  await p.send('Runtime.enable');
  await p.send('Emulation.setDeviceMetricsOverride', { width, height, deviceScaleFactor: 1, mobile: false });
  return p;
}

module.exports = { launchBrowser, closeBrowser, newPage, sleep };
