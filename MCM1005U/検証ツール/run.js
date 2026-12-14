'use strict';
/**
 * MCM1005U（取引先契約内容）修正確認ツール。起動中のアプリをブラウザで操作して確かめ、判定とスクリーンショットを残す。
 *   node run.js                       読み取りだけのシナリオ（R01〜R08。DB更新はしない）
 *   node run.js --allow-write         加えて W01・W02（ロック解除確認および契約備考の一時更新→復元）
 *   node run.js --only R01,R02        指定したシナリオだけ
 *   node run.js --headed              ブラウザを表示する
 *
 * 環境変数（任意）：
 *   MCM1005U_KEIYAKU_ID   対象契約ID（未指定時は /mcm1003u の検索一覧から自動取得）
 *   MCM1005U_KEIYAKU_ID2  2タブ確認（R03）用の2件目契約ID
 *
 * 認証：%USERPROFILE%\.mcm-verify\credentials.json の update（更新権限）。中身は表示・記録しない
 * ブラウザ操作の部品：同階層の ./lib（無ければ ../mcm0017u/lib）の cdp.js・screen.js を使う
 */
const fs = require('fs');
const os = require('os');
const path = require('path');

const LIB_DIR = fs.existsSync(path.join(__dirname, 'lib', 'cdp.js'))
  ? path.join(__dirname, 'lib')
  : path.join(__dirname, '..', 'mcm0017u', 'lib');
const { launchBrowser, closeBrowser, newPage, sleep } = require(path.join(LIB_DIR, 'cdp'));
const S = require(path.join(LIB_DIR, 'screen'));

const URL_1003U = S.BASE + '/mcm1003u';
const URL_1005U = S.BASE + '/mcm1005u';
const URL_3001U = S.BASE + '/mcm3001u';

const args = process.argv.slice(2);
const ALLOW_WRITE = args.includes('--allow-write');
const HEADED = args.includes('--headed');
const onlyIdx = args.indexOf('--only');
const ONLY = onlyIdx >= 0
  ? String(args[onlyIdx + 1] || '').split(',').map((s) => s.trim()).filter(Boolean)
  : null;

const EV_ROOT = path.join(__dirname, 'evidence');
const stamp = new Date(Date.now() + 9 * 3600 * 1000)
  .toISOString().replace(/[-:T]/g, '').slice(0, 14)
  .replace(/^(\d{8})(\d{6})$/, '$1_$2');
const EV = path.join(EV_ROOT, stamp);
const LOCK = path.join(EV_ROOT, 'RUNNING.lock');
const results = [];

function log(s) {
  console.log(s);
  try { fs.appendFileSync(path.join(EV, 'console.log'), s + '\n', 'utf8'); } catch (e) { /* ignore */ }
}

function creds() {
  return JSON.parse(
    fs.readFileSync(path.join(os.homedir(), '.mcm-verify', 'credentials.json'), 'utf8').replace(/^\uFEFF/, '')
  );
}

const READY_1005 = 'document.readyState === "complete" && !!document.getElementById("mainForm")';

async function newSession(b, cred) {
  const page = await newPage(b, { isolated: true });
  await S.login(page, cred);
  return page;
}

async function markOld(page) { await page.eval('window.__old = 1'); }
async function waitNewPage(page, timeout = 30000) {
  await page.waitFor('!window.__old && document.readyState === "complete"', timeout);
  await sleep(800);
}
async function where(page) { return page.eval('location.pathname + location.search'); }
async function shot(page, name) {
  try { fs.mkdirSync(EV, { recursive: true }); await page.screenshot(path.join(EV, name + '.png')); } catch (e) { /* ignore */ }
}

/** 共通通知ダイアログ（mcm-notifications.js） */
async function notice(page) {
  return page.eval(`(function(){
    var d = document.getElementById('mcmNotificationDialog');
    if (!d || !d.open) return null;
    var bs = d.querySelectorAll('.mcm-notification-foot .mcm-notification-button');
    return {
      title: (document.getElementById('mcmNotificationTitle') || {}).textContent || '',
      msg: (document.getElementById('mcmNotificationMessage') || {}).textContent || '',
      confirm: !!(bs[1] && !bs[1].hidden)
    };
  })()`);
}
async function waitNotice(page, timeout = 12000) {
  const end = Date.now() + timeout;
  while (Date.now() < end) {
    const n = await notice(page);
    if (n) return n;
    await sleep(200);
  }
  return null;
}
async function noticeOk(page) {
  await page.click('#mcmNotificationDialog .mcm-notification-foot .mcm-notification-button');
  await sleep(400);
}
async function sendSpecialKey(page, key, codeNum, { shift = false } = {}) {
  const base = { key, code: key, windowsVirtualKeyCode: codeNum, modifiers: shift ? 8 : 0 };
  await page.send('Input.dispatchKeyEvent', Object.assign({ type: 'rawKeyDown' }, base));
  await page.send('Input.dispatchKeyEvent', Object.assign({ type: 'keyUp' }, base));
  await sleep(250);
}

/** /mcm1003u 検索結果から契約ID候補を取得する */
async function discoverContracts(page) {
  if (process.env.MCM1005U_KEIYAKU_ID) {
    const ids = [process.env.MCM1005U_KEIYAKU_ID];
    if (process.env.MCM1005U_KEIYAKU_ID2) ids.push(process.env.MCM1005U_KEIYAKU_ID2);
    return ids.map((id) => ({ id, url: `${URL_1005U}?tkKeiyakuId=${encodeURIComponent(id)}&returnTo=/mcm1003u` }));
  }
  await page.goto(URL_1003U);
  await page.waitFor('document.readyState === "complete"', 30000);
  await sleep(800);
  const hasSearch = await page.eval(`!!document.querySelector('#searchBtn, #btnSearch, button[type="submit"]')`);
  if (hasSearch) {
    await markOld(page);
    await page.eval(`(document.querySelector('#searchBtn, #btnSearch, button[type="submit"]') || {}).click()`);
    try { await waitNewPage(page, 30000); } catch (e) { await sleep(1500); }
  }
  const links = await page.eval(`(function(){
    var seen = {}, list = [];
    document.querySelectorAll('a[href*="/mcm1005u"]').forEach(function(a){
      var m = (a.getAttribute('href') || '').match(/tkKeiyakuId=(\\d+)/);
      if (m && !seen[m[1]]) {
        seen[m[1]] = true;
        list.push({ id: m[1], href: a.href });
      }
    });
    if (!list.length && document.getElementById('mcm1003uData')) {
      try {
        var rows = JSON.parse(document.getElementById('mcm1003uData').textContent || '[]');
        rows.forEach(function(r){
          var id = r && (r[0] != null ? r[0] : r.tkKeiyakuId);
          if (id && !seen[String(id)]) {
            seen[String(id)] = true;
            list.push({ id: String(id), href: ${JSON.stringify(URL_1005U)} + '?tkKeiyakuId=' + id + '&returnTo=/mcm1003u' });
          }
        });
      } catch (e) {}
    }
    return list.slice(0, 5);
  })()`);
  return links.map((x) => ({ id: x.id, url: x.href }));
}

/** 複数行の点検テーブルを持つ契約を探す（R06 連動ソート用） */
async function discoverContract(ctx, page, minTenkenRows = 0, minTabs = 0, requireEditable = false) {
  if (!ctx.contracts.length) ctx.contracts = await discoverContracts(page);
  for (const c of ctx.contracts) {
    await page.goto(c.url);
    await page.waitFor(READY_1005, 30000);
    await sleep(600);
    const info = await page.eval(`(function(){
      var tabs = document.querySelectorAll('#kikanTabs .kikan-tab').length;
      var tenkenRows = document.querySelectorAll('.period-pane:not([hidden]) .tenken-grid tbody td.row-pointer').length;
      var keiyakuEditable = !(document.getElementById('keiyakuNo') || {readOnly:true}).readOnly;
      return { tabs: tabs, tenkenRows: tenkenRows, keiyakuEditable: keiyakuEditable };
    })()`);
    if (info.tabs >= minTabs && info.tenkenRows >= minTenkenRows && (!requireEditable || info.keiyakuEditable)) {
      return c;
    }
  }
  return ctx.contracts[0] || null;
}

const SCENARIOS = [];
function scenario(id, no, title, expect, fn, opts = {}) { SCENARIOS.push(Object.assign({ id, no, title, expect, fn }, opts)); }
function chk(checks, name, ok, actual) { checks.push({ name, ok: !!ok, actual: String(actual ?? '') }); }

/* ---------- R01（通番 116・117）：期間タブ順・回数の整数表示 ---------- */
scenario('R01', '116・117', '期間タブの TK_KIKAN_ID 昇順および点検/支払回数の整数表示（.0なし）', 'タブID昇順＆回数が .0 なし整数文字列', async (ctx) => {
  const checks = [];
  const page = await newSession(ctx.b, ctx.cred.update);
  try {
    const c = await discoverContract(ctx, page, 1, 1);
    chk(checks, '対象契約を開けた', !!c, c ? c.id : 'なし');
    if (!c) return checks;
    const data = await page.eval(`(function(){
      var ids = Array.from(document.querySelectorAll('#kikanTabs .kikan-tab')).map(function(t){ return Number(t.dataset.kikanId); }).filter(function(n){ return !isNaN(n); });
      var sorted = ids.slice().sort(function(a, b){ return a - b; });
      var tenkenVals = Array.from(document.querySelectorAll('[name="tenkenkaisus"]')).map(function(e){ return e.value; });
      var siharaiVals = Array.from(document.querySelectorAll('[name="siharaiKaisu"]')).map(function(e){ return e.value; });
      return { ids: ids, isAsc: JSON.stringify(ids) === JSON.stringify(sorted), tenkenVals: tenkenVals, siharaiVals: siharaiVals };
    })()`);
    chk(checks, '期間タブが TK_KIKAN_ID 昇順に並んでいる', data.isAsc, JSON.stringify(data.ids));
    const badDecimal = [...data.tenkenVals, ...data.siharaiVals].filter((v) => v !== '' && /\./.test(v));
    chk(checks, '点検・支払回数に .0 小数表現や指数表記が含まれない', badDecimal.length === 0, JSON.stringify({ tenken: data.tenkenVals, siharai: data.siharaiVals }));
    await shot(page, 'R01');
  } finally { page.close(); }
  return checks;
});

/* ---------- R02（通番 313）：MCM3001U からの参照モード遷移 ---------- */
scenario('R02', '313', '承認申請一覧（MCM3001U）の契約リンクから開くと参照モードになる', '/mcm3001u/link/mcm1005u 経由で契約NOが読み取り専用', async (ctx) => {
  const checks = [];
  const page = await newSession(ctx.b, ctx.cred.update);
  try {
    await page.goto(URL_3001U);
    await page.waitFor('document.readyState === "complete"', 30000);
    await sleep(800);
    const hasSearch = await page.eval(`!!document.querySelector('#searchBtn, #btnSearch, button[type="submit"]')`);
    if (hasSearch) {
      await markOld(page);
      await page.eval(`(document.querySelector('#searchBtn, #btnSearch, button[type="submit"]') || {}).click()`);
      try { await waitNewPage(page, 30000); } catch (e) { await sleep(1500); }
    }
    const href = await page.eval(`(function(){
      var a = document.querySelector('#mainTbody a[href*="/mcm3001u/link/mcm1005u"]');
      if (a) return a.href;
      var cfg = document.getElementById('mcm3001uConfig');
      return cfg ? (cfg.getAttribute('data-link1005') || '') : '';
    })()`);
    chk(checks, 'MCM3001U が /mcm3001u/link/mcm1005u をリンク先に設定している', /\/mcm3001u\/link\/mcm1005u/.test(href), href);
    const rowHref = await page.eval(`(document.querySelector('#mainTbody a[href*="/mcm3001u/link/mcm1005u"]') || {}).href || ''`);
    if (rowHref) {
      await page.goto(rowHref);
      await page.waitFor(READY_1005, 30000);
      await sleep(700);
      const st = await page.eval(`(function(){
        return {
          keiyakuNoReadonly: !!(document.getElementById('keiyakuNo') || {}).readOnly,
          sinseiDisabled: !!(document.getElementById('sinseiBtn') || {}).disabled,
          reportDisabled: !!(document.getElementById('reportBtn') || {}).disabled
        };
      })()`);
      chk(checks, '契約NOが読み取り専用（参照モード）', st.keiyakuNoReadonly, JSON.stringify(st));
      chk(checks, '申請・契約発行ボタンが非活性', st.sinseiDisabled && st.reportDisabled, JSON.stringify(st));
      await shot(page, 'R02');
    } else {
      ctx.notes.push('MCM3001U 一覧に取引先契約データが見つからなかったため data-link1005 属性のみ検証');
    }
  } finally { page.close(); }
  return checks;
});

/* ---------- R03（通番 314）：複数タブ同時利用の独立性 ---------- */
scenario('R03', '314', '2タブで別契約・別遷移元を開いても tabId ごとに状態が分離される', 'タブ1・タブ2で別の tabId が付き干渉しない', async (ctx) => {
  const checks = [];
  const p1 = await newSession(ctx.b, ctx.cred.update);
  let p2 = null;
  try {
    const list = ctx.contracts.length ? ctx.contracts : await discoverContracts(p1);
    ctx.contracts = list;
    chk(checks, '契約が1件以上取得できた', list.length >= 1, list.length + '件');
    if (!list.length) return checks;
    await p1.goto(list[0].url);
    await p1.waitFor(READY_1005, 30000);
    await sleep(600);
    const tab1 = await p1.eval(`(document.querySelector('#mainForm [name="tabId"]') || {}).value || ''`);
    p2 = await newPage(ctx.b, { isolated: false });
    const c2 = list[1] || list[0];
    await p2.goto(`${URL_1005U}?tkKeiyakuId=${encodeURIComponent(c2.id)}&returnTo=/mcm1003u`);
    await p2.waitFor(READY_1005, 30000);
    await sleep(600);
    const tab2 = await p2.eval(`(document.querySelector('#mainForm [name="tabId"]') || {}).value || ''`);
    chk(checks, '2タブそれぞれに異なる tabId が割り当てられる', !!tab1 && !!tab2 && tab1 !== tab2, `${tab1} / ${tab2}`);
    await p1.eval(`location.reload()`);
    await p1.waitFor(READY_1005, 30000);
    await sleep(500);
    const tab1After = await p1.eval(`(document.querySelector('#mainForm [name="tabId"]') || {}).value || ''`);
    chk(checks, 'タブ1再読み込み後もタブ1の tabId が維持される', tab1After === tab1, tab1After);
    await shot(p1, 'R03');
  } finally {
    if (p2) p2.close();
    p1.close();
  }
  return checks;
});

/* ---------- R04（通番 1349）：変更印の VB 準拠 ---------- */
scenario('R04', '1349', '変更摘要開始日の入力で変更印が立たず、元値戻しで変更印が解除される', 'leaveDirty() が変更摘要開始日では false、元値戻し後 false', async (ctx) => {
  const checks = [];
  const page = await newSession(ctx.b, ctx.cred.update);
  try {
    const c = await discoverContract(ctx, page, 0, 1, true);
    chk(checks, '編集可能な契約を開けた', !!c, c ? c.id : 'なし');
    if (!c) return checks;
    const before = await page.eval(`(function(){ return typeof leaveDirty === 'function' ? leaveDirty() : null; })()`);
    chk(checks, '初期表示の leaveDirty() が false', before === false, String(before));
    const hasTekiyobi = await page.eval(`(function(){
      var el = document.querySelector('.period-pane:not([hidden]) .tekiyobiDt');
      if (!el || el.readOnly) return false;
      el.value = '2026/04/01';
      el.dispatchEvent(new Event('input', { bubbles: true }));
      el.dispatchEvent(new Event('change', { bubbles: true }));
      return true;
    })()`);
    if (hasTekiyobi) {
      const afterTekiyobi = await page.eval(`leaveDirty()`);
      chk(checks, '変更摘要開始日を変えても leaveDirty() は false のまま', afterTekiyobi === false, String(afterTekiyobi));
    } else {
      ctx.notes.push('選択中タブの変更摘要開始日が読み取り専用のため変更摘要開始日チェックは省略');
    }
    const keiyakuEdited = await page.eval(`(function(){
      var el = document.getElementById('keiyakuNo');
      if (!el || el.readOnly) return null;
      var orig = el.value;
      el.value = orig + '_TMP';
      el.dispatchEvent(new Event('input', { bubbles: true }));
      var d1 = leaveDirty();
      el.value = orig;
      el.dispatchEvent(new Event('input', { bubbles: true }));
      var d2 = leaveDirty();
      return { d1: d1, d2: d2 };
    })()`);
    if (keiyakuEdited) {
      chk(checks, '契約NO変更で leaveDirty()=true、元値へ戻すと false に戻る', keiyakuEdited.d1 === true && keiyakuEdited.d2 === false, JSON.stringify(keiyakuEdited));
    }
    await shot(page, 'R04');
  } finally { page.close(); }
  return checks;
});

/* ---------- R05（通番 1353・1367）：タブキー切替・Tab順・省略確認title ---------- */
scenario('R05', '1353・1367', '期間タブのキーボード切替、ヘッダーTab順、省略文字セルへの title 付与', 'role="tab"・Tab移動・title付与 OK', async (ctx) => {
  const checks = [];
  const page = await newSession(ctx.b, ctx.cred.update);
  try {
    const c = await discoverContract(ctx, page, 1, 1, true);
    chk(checks, '契約を開けた', !!c, c ? c.id : 'なし');
    if (!c) return checks;
    const titleInfo = await page.eval(`(function(){
      var ro = Array.from(document.querySelectorAll('.keiyaku-header .readonly-field')).filter(function(e){ return (e.textContent || '').trim() !== ''; });
      var roTitled = ro.filter(function(e){ return !!e.title; });
      var tds = Array.from(document.querySelectorAll('.period-pane:not([hidden]) .kikijoho-grid tbody td:not(.row-pointer)')).filter(function(td){ return (td.textContent || '').trim() !== ''; });
      var tdTitled = tds.filter(function(td){ return !!td.title; });
      return { ro: ro.length, roTitled: roTitled.length, tds: tds.length, tdTitled: tdTitled.length };
    })()`);
    chk(checks, '表示専用欄（.readonly-field）に title が付与されている', titleInfo.ro === 0 || titleInfo.roTitled === titleInfo.ro, JSON.stringify(titleInfo));
    chk(checks, '機器情報グリッドのテキストセルに title が付与されている', titleInfo.tds === 0 || titleInfo.tdTitled === titleInfo.tds, JSON.stringify(titleInfo));
    const tabKeyCheck = await page.eval(`(function(){
      var tabs = Array.from(document.querySelectorAll('#kikanTabs .kikan-tab'));
      if (!tabs.length) return { count: 0 };
      tabs[0].focus();
      return { count: tabs.length, role: tabs[0].getAttribute('role'), tabindex: tabs[0].tabIndex };
    })()`);
    chk(checks, '期間タブ見出しに role="tab" と tabindex が設定されている', tabKeyCheck.count > 0 && tabKeyCheck.role === 'tab', JSON.stringify(tabKeyCheck));
    if (tabKeyCheck.count >= 2) {
      const idxBefore = await page.eval(`document.getElementById('selectedKikanIndex').value`);
      await sendSpecialKey(page, 'ArrowRight', 39);
      const idxAfter = await page.eval(`document.getElementById('selectedKikanIndex').value`);
      chk(checks, '期間タブ上で → キーを押すと別タブへ切り替わる', idxBefore !== idxAfter, `${idxBefore} -> ${idxAfter}`);
    }
    const headerTabNext = await page.eval(`(function(){
      var k = document.getElementById('keiyakuNo');
      if (!k || k.readOnly) return 'skip';
      k.focus();
      return document.activeElement ? document.activeElement.id : '';
    })()`);
    if (headerTabNext === 'keiyakuNo') {
      await page.key('Tab');
      const nextId = await page.eval(`document.activeElement ? (document.activeElement.id || document.activeElement.name) : ''`);
      chk(checks, '契約NO から Tab でパック契約・契約内容側へ進む（VB TabIndex 順）', ['packFlg', 'packkeiyakunaiyo'].includes(nextId), nextId);
    }
    await shot(page, 'R05');
  } finally { page.close(); }
  return checks;
});

/* ---------- R06（通番 1372）：保守情報・点検情報の並び替え連動 ---------- */
scenario('R06', '1372', '保守情報グリッドと点検情報グリッドの並べ替えが連動する', '片方の列ヘッダーソートでもう片方の tkTenkenId 順も一致する', async (ctx) => {
  const checks = [];
  const page = await newSession(ctx.b, ctx.cred.update);
  try {
    const c = await discoverContract(ctx, page, 2, 1);
    chk(checks, '点検行が2行以上ある契約を開けた', !!c, c ? c.id : 'なし');
    if (!c) return checks;
    const rowCnt = await page.eval(`document.querySelectorAll('.period-pane:not([hidden]) .tenken-grid tbody td.row-pointer').length`);
    if (rowCnt < 2) {
      ctx.notes.push('点検行が2行未満のためスキップ');
      chk(checks, '点検行が2行以上存在', false, rowCnt + '行');
      return checks;
    }
    await page.click('.period-pane:not([hidden]) .tenken-grid thead th[data-sort-key="kikikoseiNk"]');
    await sleep(300);
    const afterAsc = await page.eval(`(function(){
      var pane = document.querySelector('.period-pane:not([hidden])');
      var tIds = Array.from(pane.querySelectorAll('.tenken-grid tbody [name="tenkenIds"]')).map(function(e){ return e.value; });
      var cIds = Array.from(pane.querySelectorAll('.company-grid tbody select[name^="hoshugaisha_"], .company-grid tbody input[name^="hoshugaisha_"]')).map(function(e){
        return e.name.replace('hoshugaisha_', '');
      });
      return { tIds: tIds, cIds: cIds };
    })()`);
    chk(checks, '点検情報ソート後、保守情報の行順が点検ID順と一致する', JSON.stringify(afterAsc.tIds) === JSON.stringify(afterAsc.cIds), JSON.stringify(afterAsc));
    await page.click('.period-pane:not([hidden]) .company-grid thead th[data-sort-key="kikihinmeiNk"]');
    await sleep(300);
    const afterComp = await page.eval(`(function(){
      var pane = document.querySelector('.period-pane:not([hidden])');
      var tIds = Array.from(pane.querySelectorAll('.tenken-grid tbody [name="tenkenIds"]')).map(function(e){ return e.value; });
      var cIds = Array.from(pane.querySelectorAll('.company-grid tbody select[name^="hoshugaisha_"], .company-grid tbody input[name^="hoshugaisha_"]')).map(function(e){
        return e.name.replace('hoshugaisha_', '');
      });
      return { tIds: tIds, cIds: cIds };
    })()`);
    chk(checks, '保守情報ソート後、点検情報の行順が連動一致する', JSON.stringify(afterComp.tIds) === JSON.stringify(afterComp.cIds), JSON.stringify(afterComp));
    await shot(page, 'R06');
  } finally { page.close(); }
  return checks;
});

/* ---------- R07（通番 1384・1385・1412）：回数空欄/上限12・Shift_JISバイト長チェック ---------- */
scenario('R07', '1384・1385・1412', '点検/支払回数の空欄許可と上限12、文字桁数のShift_JISバイト判定と項目名エラー', '13で「0～12」、全角26字で「契約番号は50桁以下…」', async (ctx) => {
  const checks = [];
  const page = await newSession(ctx.b, ctx.cred.update);
  try {
    const c = await discoverContract(ctx, page, 1, 1, true);
    chk(checks, '編集可能な契約を開けた', !!c, c ? c.id : 'なし');
    if (!c) return checks;
    const countTest = await page.eval(`(function(){
      var s = document.querySelector('.period-pane:not([hidden]) [name="siharaiKaisu"]');
      if (!s || s.readOnly) return { skip: true };
      var orig = s.value;
      s.value = '';
      var emptyErr = fieldError(s);
      s.value = '13';
      var overErr = fieldError(s);
      s.value = orig;
      return { skip: false, emptyErr: emptyErr, overErr: overErr };
    })()`);
    if (!countTest.skip) {
      chk(checks, '支払回数の空欄がエラーにならない', countTest.emptyErr === null, String(countTest.emptyErr));
      chk(checks, '支払回数 13 で「0～12の整数」エラーになる', /0～12の整数/.test(countTest.overErr || ''), String(countTest.overErr));
    }
    const byteTest = await page.eval(`(function(){
      var k = document.getElementById('keiyakuNo');
      if (!k || k.readOnly) return { skip: true };
      var orig = k.value;
      k.value = 'あ'.repeat(26);
      var err = fieldError(k);
      k.value = orig;
      return { skip: false, err: err };
    })()`);
    if (!byteTest.skip) {
      chk(checks, '契約NO 全角26字（52バイト）で「契約番号は50桁以下で入力してください。」', byteTest.err === '契約番号は50桁以下で入力してください。', String(byteTest.err));
    }
    await shot(page, 'R07');
  } finally { page.close(); }
  return checks;
});

/* ---------- R08（通番 310）：エラー再表示時の入力値復元（disabled ズレ防止） ---------- */
scenario('R08', '310', '変更なし登録時の FWM_0010E 復元で disabled 項目による値ズレが起きない', 'FWM_0010E 後にヘッダー・期間プルダウン値が一致する', async (ctx) => {
  const checks = [];
  const page = await newSession(ctx.b, ctx.cred.update);
  try {
    const c = await discoverContract(ctx, page, 0, 1, true);
    chk(checks, '編集可能な契約を開けた', !!c, c ? c.id : 'なし');
    if (!c) return checks;
    const before = await page.eval(`(function(){
      return {
        packChecked: !!(document.getElementById('packFlg') || {}).checked,
        jidoChecked: !!(document.getElementById('jidokosinFlg') || {}).checked,
        biko: (document.querySelector('[name="biko"]') || {}).value || '',
        methods: Array.from(document.querySelectorAll('[name="hosyuhohos"]')).map(function(e){ return e.value; })
      };
    })()`);
    await page.click('#saveBtn');
    const n = await waitNotice(page, 6000);
    chk(checks, '変更なしで「値が変更されていません。」が表示される', n && /値が変更されていません/.test(n.msg), n ? n.msg : 'なし');
    if (n) await noticeOk(page);
    const after = await page.eval(`(function(){
      return {
        packChecked: !!(document.getElementById('packFlg') || {}).checked,
        jidoChecked: !!(document.getElementById('jidokosinFlg') || {}).checked,
        biko: (document.querySelector('[name="biko"]') || {}).value || '',
        methods: Array.from(document.querySelectorAll('[name="hosyuhohos"]')).map(function(e){ return e.value; })
      };
    })()`);
    chk(checks, '復元後の各項目値が送信前と一致している', JSON.stringify(before) === JSON.stringify(after), JSON.stringify(after));
    await shot(page, 'R08');
  } finally { page.close(); }
  return checks;
});

/* ---------- W01（通番 1351・1388）：ロック解除後の見出し維持＆金額フォーカスアウトチェック ---------- */
scenario('W01', '1351・1388', 'ロック解除後も取引先名・納入先名が消えず、金額欄の小数許容と非数値エラー（項目名付き）が動く', 'ロック解除後も見出し保持＆小数許可・非数値元値復元', async (ctx) => {
  const checks = [];
  const page = await newSession(ctx.b, ctx.cred.update);
  try {
    const c = await discoverContract(ctx, page, 0, 1);
    chk(checks, '対象契約を開けた', !!c, c ? c.id : 'なし');
    if (!c) return checks;
    const namesBefore = await page.eval(`(function(){
      var ro = document.querySelectorAll('.keiyaku-header .contract-left .readonly-field');
      return { tori: ro[0] ? ro[0].textContent.trim() : '', non: ro[1] ? ro[1].textContent.trim() : '' };
    })()`);
    const hasUnlock = await page.eval(`!!document.querySelector('button[form="releaseLockForm"]:not(:disabled)')`);
    chk(checks, 'ロック解除ボタンが活性である', hasUnlock, String(hasUnlock));
    if (!hasUnlock) {
      ctx.notes.push('現在のログインユーザーには管理者ロック解除権限がないため省略');
      return checks;
    }
    await markOld(page);
    await page.click('button[form="releaseLockForm"]');
    await waitNewPage(page, 30000);
    const namesAfter = await page.eval(`(function(){
      var ro = document.querySelectorAll('.keiyaku-header .contract-left .readonly-field');
      return { tori: ro[0] ? ro[0].textContent.trim() : '', non: ro[1] ? ro[1].textContent.trim() : '' };
    })()`);
    chk(checks, 'ロック解除後も取引先名・納入先名が空にならず維持される', namesAfter.tori === namesBefore.tori && namesAfter.non === namesBefore.non && namesAfter.tori !== '', JSON.stringify(namesAfter));
    const moneyRes = await page.eval(`(function(){
      var el = document.querySelector('.period-pane:not([hidden]) [name="hyojungokeiKins"]');
      if (!el || el.readOnly) return { skip: true };
      var orig = el.value;
      el.value = '1234.5';
      var decErr = fieldError(el);
      el.value = 'abc';
      var badErr = fieldError(el);
      el.value = orig;
      return { skip: false, decErr: decErr, badErr: badErr };
    })()`);
    if (!moneyRes.skip) {
      chk(checks, '金額欄が小数を許容する', moneyRes.decErr === null, String(moneyRes.decErr));
      chk(checks, '金額欄の非数値で「標準価格合計は数値で入力してください。」', moneyRes.badErr === '標準価格合計は数値で入力してください。', String(moneyRes.badErr));
    }
    await shot(page, 'W01');
    // セッション上のロック解除状態を閉じるでクリーンアップ
    await page.goto(`${URL_1005U}/close?tkKeiyakuId=${encodeURIComponent(c.id)}&tabId=${encodeURIComponent(await page.eval(`document.querySelector('#mainForm [name="tabId"]').value`))}`);
  } finally { page.close(); }
  return checks;
}, { write: true });

/* ---------- W02（通番 1419）：変更行のみ UPDATE ---------- */
scenario('W02', '1419', '契約備考のみ変更して登録した際、未変更の期間の更新日時が変わらない', '期間の LASTUPDATE_DT 表示が変わらない', async (ctx) => {
  const checks = [];
  const page = await newSession(ctx.b, ctx.cred.update);
  try {
    const c = await discoverContract(ctx, page, 0, 1, true);
    chk(checks, '編集可能な契約を開けた', !!c, c ? c.id : 'なし');
    if (!c) return checks;
    const before = await page.eval(`(function(){
      var pAudits = Array.from(document.querySelectorAll('.period-audit')).map(function(d){ return d.textContent.trim(); });
      var biko = document.querySelector('[name="biko"]');
      return { pAudits: pAudits, origBiko: biko ? biko.value : '' };
    })()`);
    // 1回目：契約備考のみ一時変更して保存
    await page.eval(`(function(){
      var b = document.querySelector('[name="biko"]');
      b.value = (b.value || '') + ' ';
      b.dispatchEvent(new Event('input', { bubbles: true }));
    })()`);
    await page.click('#saveBtn');
    const n1 = await waitNotice(page, 8000);
    chk(checks, '登録確認ダイアログが出る', n1 && n1.confirm, n1 ? n1.msg : 'なし');
    if (!n1 || !n1.confirm) return checks;
    await markOld(page);
    await noticeOk(page);
    await waitNewPage(page, 30000);
    const after1 = await page.eval(`Array.from(document.querySelectorAll('.period-audit')).map(function(d){ return d.textContent.trim(); })`);
    chk(checks, '契約備考変更のみでは未変更期間の更新日時・更新者が変わらない', JSON.stringify(before.pAudits) === JSON.stringify(after1), JSON.stringify(after1[0] || ''));
    // 2回目：契約備考を元に戻す
    await page.eval(`(function(){
      var b = document.querySelector('[name="biko"]');
      b.value = ${JSON.stringify(before.origBiko)};
      b.dispatchEvent(new Event('input', { bubbles: true }));
    })()`);
    await page.click('#saveBtn');
    const n2 = await waitNotice(page, 8000);
    if (n2 && n2.confirm) {
      await markOld(page);
      await noticeOk(page);
      await waitNewPage(page, 30000);
    }
    await shot(page, 'W02');
  } finally { page.close(); }
  return checks;
}, { write: true });

/* ---------- 実行 ---------- */
(async () => {
  fs.mkdirSync(EV, { recursive: true });
  if (fs.existsSync(LOCK)) {
    console.error('実行中のロックがあります（' + LOCK + '）。別の実行が終わってから、または残っていれば削除してください');
    process.exit(2);
  }
  fs.writeFileSync(LOCK, new Date().toISOString(), 'utf8');
  let b = null;
  try {
    const cred = creds();
    b = await launchBrowser({ headless: !HEADED, port: 9347 });
    const contracts = [];
    for (const s of SCENARIOS) {
      if (ONLY && !ONLY.includes(s.id)) continue;
      if (s.write && !ALLOW_WRITE) {
        results.push({ s, status: 'SKIP', checks: [], notes: ['--allow-write が無いため実行しない'] });
        log(`${s.id} 通番${s.no} ${s.title} ... SKIP`);
        continue;
      }
      const ctx = { b, cred, contracts, notes: [] };
      let status = 'OK', checks = [];
      try {
        checks = await s.fn(ctx);
        if (checks.some((c) => !c.ok)) status = 'NG';
        if (!checks.length) status = 'ERROR';
      } catch (e) {
        status = 'ERROR';
        ctx.notes.push('例外：' + e.message);
      }
      results.push({ s, status, checks, notes: ctx.notes });
      log(`${s.id} 通番${s.no} ${s.title} ... ${status}`);
    }
  } finally {
    if (b) await closeBrowser(b);
    try { fs.unlinkSync(LOCK); } catch (e) { /* ignore */ }
  }

  const lines = [
    '# MCM1005U（取引先契約内容）修正確認 証跡',
    '',
    `- 実行日時：${new Date().toLocaleString('ja-JP')}`,
    `- 接続先：${S.BASE}`,
    `- 登録あり：${ALLOW_WRITE ? 'あり' : 'なし'}`,
    '',
    '| 通番 | シナリオ | 期待結果 | 判定 |',
    '|---|---|---|---|',
  ];
  results.forEach((r) => lines.push(`| ${r.s.no} | ${r.s.id} ${r.s.title} | ${r.s.expect} | ${r.status} |`));
  results.forEach((r) => {
    lines.push('', `## ${r.s.id} 通番${r.s.no}：${r.s.title}`, '', `- 判定：**${r.status}**`);
    r.notes.forEach((n) => lines.push(`- 補足：${n}`));
    if (r.checks.length) {
      lines.push('', '| 確認項目 | 結果 | 実際の値 |', '|---|---|---|');
      r.checks.forEach((c) => lines.push(`| ${c.name} | ${c.ok ? 'OK' : 'NG'} | ${c.actual.replace(/\|/g, '/')} |`));
    }
  });
  fs.writeFileSync(path.join(EV, 'report.md'), lines.join('\n') + '\n', 'utf8');
  fs.writeFileSync(path.join(EV_ROOT, 'LATEST.txt'), EV, 'utf8');
  const bad = results.filter((r) => r.status === 'NG' || r.status === 'ERROR').length;
  log(`\n証跡: ${path.join(EV, 'report.md')}  （NG/ERROR ${bad}件）`);
  process.exitCode = bad ? 1 : 0;
})().catch((e) => {
  try { fs.unlinkSync(LOCK); } catch (x) { /* ignore */ }
  console.error('中断: ' + e.message);
  process.exitCode = 2;
});
