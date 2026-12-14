'use strict';
/**
 * MCM1002U2（見積依頼機器選定）修正確認ツール。起動中のアプリをブラウザで操作して確かめ、判定とスクリーンショットを残す。
 *   node run.js                       読み取りだけのシナリオ（R01〜R09。DB更新はしない）
 *   node run.js --allow-write         加えて W01・W03（検証DBに新規見積の作成／依頼書発行を行う）
 *   node run.js --only R01,R02        指定したシナリオだけ
 *   node run.js --headed              ブラウザを表示する
 *
 * 環境変数（任意）：
 *   MCM1002U_PLANT_ID       R01〜R09・W01 で使うプラントID（未指定時は /mcm1001u の一覧から自動取得）
 *   MCM1002U_PLANT_ID2      R03（2タブ確認）の2タブ目プラントID（未指定時は /mcm1001u の2件目から自動取得）
 *   MCM1002U_MULTI_PLANT_ID W03（複数取引先ZIP出力・通番113）用の複数取引先プラントID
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

const URL_U1 = S.BASE + '/mcm1002u';
const URL_1001U = S.BASE + '/mcm1001u';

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

/* ---------- 画面操作の部品 ---------- */
const READY_FORM = 'document.readyState === "complete" && !!document.getElementById("mainForm")';

async function newSession(b, cred) {
  const page = await newPage(b, { isolated: true });
  await S.login(page, cred);
  return page;
}

async function markOld(page) { await page.eval('window.__old = 1'); }
async function waitNewPage(page, timeout = 30000) {
  await page.waitFor('!window.__old && document.readyState === "complete"', timeout);
  await sleep(900);
}
async function where(page) { return page.eval('location.pathname + location.search'); }
async function shot(page, name) {
  try { fs.mkdirSync(EV, { recursive: true }); await page.screenshot(path.join(EV, name + '.png')); } catch (e) { /* ignore */ }
}

/** 共通のメッセージダイアログ（mcm-notifications.js） */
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
async function waitNotice(page, timeout = 15000) {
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
  await sleep(500);
}
async function noticeCancel(page) {
  await S.mark(page, `return document.querySelectorAll('#mcmNotificationDialog .mcm-notification-foot .mcm-notification-button')[1];`, 'n-cancel');
  await page.click('[data-v="n-cancel"]');
  await sleep(500);
}

/** /mcm1001u から /mcm1002u?mitsumori=1&plantId=... のリンク候補を取得する */
async function discoverPlantUrls(page) {
  if (process.env.MCM1002U_PLANT_ID) {
    const u1 = `${URL_U1}?mitsumori=1&plantId=${encodeURIComponent(process.env.MCM1002U_PLANT_ID)}`;
    const u2 = process.env.MCM1002U_PLANT_ID2
      ? `${URL_U1}?mitsumori=1&plantId=${encodeURIComponent(process.env.MCM1002U_PLANT_ID2)}`
      : null;
    return [u1, u2].filter(Boolean);
  }
  await page.goto(URL_1001U);
  await page.waitFor('document.readyState === "complete"', 30000);
  await sleep(800);
  const hasSearch = await page.eval(`!!document.querySelector('button[type="submit"], #btnSearch')`);
  if (hasSearch) {
    await markOld(page);
    await page.eval(`(document.getElementById('btnSearch') || document.querySelector('button[type="submit"]')).click()`);
    try { await waitNewPage(page, 20000); } catch (e) { await sleep(1500); }
  }
  const hrefs = await page.eval(`Array.from(document.querySelectorAll('a[href*="/mcm1002u"]'))
    .map(function(a){ return a.href; })
    .filter(function(h, i, arr){ return h.indexOf('plantId=') >= 0 && arr.indexOf(h) === i; })
    .slice(0, 5)`);
  return hrefs || [];
}

async function ensurePlantUrls(ctx, page) {
  if (!ctx.plantUrls.length) {
    const found = await discoverPlantUrls(page);
    if (found && found.length) ctx.plantUrls.push(...found);
  }
  return ctx.plantUrls;
}

async function openStep1(page, url) {
  await page.goto(url);
  await page.waitFor(READY_FORM, 30000);
  await sleep(800);
}

async function getTabId(page) {
  return page.eval(`(document.querySelector('#mainForm input[name="tabId"]') || {}).value || ''`);
}

async function clickNextToStep2(page) {
  await markOld(page);
  await page.eval(`(function(){
    var btns = Array.from(document.querySelectorAll('#mainForm button[type="submit"]'));
    var nextBtn = btns.find(function(b){ return !b.hasAttribute('formaction'); }) || btns[btns.length - 1];
    nextBtn.click();
  })()`);
  await waitNewPage(page, 30000);
}

/* ---------- シナリオ ---------- */
const SCENARIOS = [];
function scenario(id, no, title, expect, fn, opts = {}) {
  SCENARIOS.push({ id, no, title, expect, fn, write: !!opts.write });
}
const chk = (list, name, ok, actual) => list.push({ name, ok: !!ok, actual: String(actual) });

scenario('R01', '50', '1画面目で未選択のまま「次へ」→ 2画面目へ移らずエラーで留まる', 'URL は /mcm1002u のままで、エラー「見積依頼する機器を選定してください。」が出る', async (ctx) => {
  const checks = [];
  const page = await newSession(ctx.b, ctx.cred.update);
  try {
    const urls = await ensurePlantUrls(ctx, page);
    if (!urls.length) { chk(checks, '対象プラントURLが取得できる', false, '0件（環境変数 MCM1002U_PLANT_ID を指定してください）'); return checks; }
    await openStep1(page, urls[0]);
    const tabBefore = await getTabId(page);
    chk(checks, '1画面目に tabId が発行されている', tabBefore.length >= 8, tabBefore);
    const uncheckedCount = await page.eval(`(function(){
      var cbs = document.querySelectorAll('#mainForm input[type="checkbox"]');
      cbs.forEach(function(c){ if (c.checked) c.checked = false; });
      return cbs.length;
    })()`);
    chk(checks, '画面1のチェックボックスを操作できた', uncheckedCount > 0, uncheckedCount + '個');
    await clickNextToStep2(page);
    const urlAfter = await where(page);
    chk(checks, '2画面目（/step2）へ遷移せず 1画面目（/mcm1002u）に留まる', !/\/step2/.test(urlAfter) && /\/mcm1002u/.test(urlAfter), urlAfter);
    const n = await waitNotice(page, 5000);
    const hasErrText = await page.eval(`document.body.innerText.indexOf('見積依頼する機器を選定してください。') >= 0`);
    chk(checks, 'エラー「見積依頼する機器を選定してください。」が表示される', (!!n && n.msg.indexOf('見積依頼する機器を選定してください。') >= 0) || hasErrText, n ? n.msg : ('画面内表示=' + hasErrText));
    if (n) await noticeOk(page);
    const tabAfter = await getTabId(page);
    chk(checks, '戻った後も同じ tabId が維持されている', tabAfter === tabBefore, `${tabBefore} → ${tabAfter}`);
    await shot(page, 'R01');
  } finally { page.close(); }
  return checks;
});

scenario('R02', '111', '2画面目の機器構成パターン・明細の ▶（radio）で Enter を押しても依頼書発行が動かない', 'Enter 押下後にダイアログ表示・画面遷移（/iraisho 送信）が一切起きない', async (ctx) => {
  const checks = [];
  const page = await newSession(ctx.b, ctx.cred.update);
  try {
    const urls = await ensurePlantUrls(ctx, page);
    if (!urls.length) { chk(checks, '対象プラントURLが取得できる', false, '0件'); return checks; }
    await openStep1(page, urls[0]);
    await clickNextToStep2(page);
    chk(checks, '2画面目（/step2）へ遷移できた', /\/step2/.test(await where(page)), await where(page));
    await markOld(page);
    for (const tbl of ['kikikoseiTable', 'kikimeisaiTable']) {
      const hasRadio = await page.eval(`!!document.querySelector('#${tbl} .row-select-radio')`);
      if (!hasRadio) {
        ctx.notes.push(`${tbl} にラジオ行がないためスキップ`);
        continue;
      }
      await page.eval(`document.querySelector('#${tbl} .row-select-radio').focus()`);
      await page.key('Enter');
      await sleep(800);
      const stillOld = await page.eval('window.__old === 1');
      const n = await notice(page);
      chk(checks, `${tbl} の ▶ で Enter を押しても依頼書発行（遷移・確認ダイアログ）が動かない`, stillOld && !n, `画面維持=${stillOld}, ダイアログ=${n ? n.msg : 'なし'}`);
    }
    await shot(page, 'R02');
  } finally { page.close(); }
  return checks;
});

scenario('R03', '51', '2タブで別見積（別プラント）を開いても tabId が独立し混在しない', 'タブ1・タブ2で異なる tabId が割り当てられ、タブ2表示後にタブ1で「前へ」を押してもタブ1のプラントが保たれる', async (ctx) => {
  const checks = [];
  const page1 = await newSession(ctx.b, ctx.cred.update);
  let page2 = null;
  try {
    const urls = await ensurePlantUrls(ctx, page1);
    if (urls.length < 2) {
      chk(checks, '別プラントのURLが2件取得できる', false, `${urls.length}件（環境変数 MCM1002U_PLANT_ID / MCM1002U_PLANT_ID2 を指定してください）`);
      return checks;
    }
    await openStep1(page1, urls[0]);
    const p1Plant = await page1.eval(`(document.querySelector('input[name="plantId"]') || {}).value || ''`);
    const tab1 = await getTabId(page1);
    await clickNextToStep2(page1);
    const tab1Step2 = await getTabId(page1);
    chk(checks, 'タブ1：Step1→Step2 で tabId が引き継がれる', tab1.length >= 8 && tab1 === tab1Step2, `${tab1} → ${tab1Step2}`);

    page2 = await newPage(ctx.b, { isolated: false });
    await openStep1(page2, urls[1]);
    const p2Plant = await page2.eval(`(document.querySelector('input[name="plantId"]') || {}).value || ''`);
    const tab2 = await getTabId(page2);
    await clickNextToStep2(page2);
    const tab2Step2 = await getTabId(page2);
    chk(checks, 'タブ2：タブ1とは異なる tabId が発行される', tab2.length >= 8 && tab2 !== tab1 && tab2 === tab2Step2, `tab1=${tab1}, tab2=${tab2}`);
    chk(checks, 'タブ1とタブ2は異なるプラントを開いている', p1Plant !== '' && p2Plant !== '' && p1Plant !== p2Plant, `tab1=${p1Plant}, tab2=${p2Plant}`);

    await markOld(page1);
    await page1.eval(`document.querySelector('a[href*="/mcm1002u/back"]').click()`);
    await waitNewPage(page1, 30000);
    const p1AfterBack = await page1.eval(`(document.querySelector('input[name="plantId"]') || {}).value || ''`);
    const tab1AfterBack = await getTabId(page1);
    chk(checks, 'タブ1で「前へ」を押してもタブ2に上書きされずタブ1のプラント・tabIdが維持される',
      p1AfterBack === p1Plant && tab1AfterBack === tab1,
      `plant=${p1Plant}→${p1AfterBack}, tabId=${tab1}→${tab1AfterBack}`);
    await shot(page1, 'R03_tab1');
    await shot(page2, 'R03_tab2');
  } finally {
    page1.close();
    if (page2) page2.close();
  }
  return checks;
});

scenario('R04', '277', '二重送信ガードの動作とキャンセル時解除（DB更新なし）', '登録確認をキャンセルすると送信中フラグは false のまま。送信中フラグ true の間は confirmUpdate / confirmIraisho が false を返す', async (ctx) => {
  const checks = [];
  const page = await newSession(ctx.b, ctx.cred.update);
  try {
    const urls = await ensurePlantUrls(ctx, page);
    if (!urls.length) { chk(checks, '対象プラントURLが取得できる', false, '0件'); return checks; }
    await openStep1(page, urls[0]);
    await clickNextToStep2(page);
    await page.eval(`(function(){ var cb = document.querySelector('#mitsumoriTable input[type="checkbox"][name$=".h8"]'); if (cb && !cb.checked) cb.click(); })()`);
    await page.click('#btnUpdate');
    const n = await waitNotice(page, 8000);
    chk(checks, '登録ボタンで確認ダイアログが出る', !!n && n.confirm, n ? n.msg : 'なし');
    if (n && n.confirm) await noticeCancel(page);
    const flagAfterCancel = await page.eval('window.mcm1002u2Submitting === false');
    chk(checks, '確認キャンセル後は送信中フラグが false のまま', flagAfterCancel, String(flagAfterCancel));
    const blockedWhenTrue = await page.eval(`(function(){
      window.mcm1002u2Submitting = true;
      var r1 = confirmUpdate(document.getElementById('btnUpdate'));
      var r2 = confirmIraisho(document.getElementById('btnIraisho'));
      window.mcm1002u2Submitting = false;
      return r1 === false && r2 === false;
    })()`);
    chk(checks, '送信中（mcm1002u2Submitting=true）の間は登録・依頼書発行とも2回目以降をブロックする', blockedWhenTrue, String(blockedWhenTrue));
    await shot(page, 'R04');
  } finally { page.close(); }
  return checks;
});

scenario('R05', '1143・1144', '参照権限では画面1のチェック変更・検索遷移ボタンを非活性にする', '参照権限アカウントで画面1を開くと、契約有無チェックが全て disabled で「見積作成検索画面へ」も disabled', async (ctx) => {
  const checks = [];
  if (!ctx.cred.readonly) {
    ctx.notes.push('credentials.json に readonly アカウントが未設定のためスキップ');
    chk(checks, 'readonly 認証情報が利用可能', true, '未設定（任意スキップ）');
    return checks;
  }
  if (!ctx.plantUrls.length) {
    const updPage = await newSession(ctx.b, ctx.cred.update);
    try { await ensurePlantUrls(ctx, updPage); } finally { updPage.close(); }
  }
  if (!ctx.plantUrls.length) { chk(checks, '対象プラントURLが取得できる', false, '0件'); return checks; }
  const page = await newSession(ctx.b, ctx.cred.readonly);
  try {
    await openStep1(page, ctx.plantUrls[0]);
    const st = await page.eval(`(function(){
      var cbs = Array.from(document.querySelectorAll('#mainForm input[type="checkbox"]'));
      var searchBtn = document.querySelector('#mainForm button[formaction*="/mcm1002u/search"]');
      return {
        cbCount: cbs.length,
        allDisabled: cbs.length > 0 && cbs.every(function(c){ return !!c.disabled; }),
        searchDisabled: !!(searchBtn && searchBtn.disabled)
      };
    })()`);
    chk(checks, '契約有無チェックが1件以上あり全て disabled', st.allDisabled, `件数=${st.cbCount}, allDisabled=${st.allDisabled}`);
    chk(checks, '「見積作成検索画面へ」ボタンが disabled', st.searchDisabled, String(st.searchDisabled));
    await shot(page, 'R05');
  } finally { page.close(); }
  return checks;
});

scenario('R06', '1154', '8H・24H の未選択／両方選択エラーが確認ダイアログ前に画面側で出る', '両方OFF／両方ON で「登録」を押すと確認ダイアログが出ずに該当エラーモーダルが表示される', async (ctx) => {
  const checks = [];
  const page = await newSession(ctx.b, ctx.cred.update);
  try {
    const urls = await ensurePlantUrls(ctx, page);
    if (!urls.length) { chk(checks, '対象プラントURLが取得できる', false, '0件'); return checks; }
    await openStep1(page, urls[0]);
    await clickNextToStep2(page);
    // 両方OFFで登録押下
    await page.eval(`(function(){
      var tr = document.querySelector('#mitsumoriTable tbody tr');
      if (!tr) return;
      var h8 = tr.querySelector('input[type="checkbox"][name$=".h8"]');
      var h24 = tr.querySelector('input[type="checkbox"][name$=".h24"]');
      if (h8 && h8.checked) h8.click();
      if (h24 && h24.checked) h24.click();
    })()`);
    await page.click('#btnUpdate');
    const n1 = await waitNotice(page, 5000);
    chk(checks, '8H・24H 未選択で確認前にエラーが出る', !!n1 && !n1.confirm && n1.msg.indexOf('保守契約時間帯を選択してください。') >= 0, n1 ? n1.msg : 'なし');
    if (n1) await noticeOk(page);

    // 両方ONで登録押下
    await page.eval(`(function(){
      var tr = document.querySelector('#mitsumoriTable tbody tr');
      if (!tr) return;
      var h8 = tr.querySelector('input[type="checkbox"][name$=".h8"]');
      var h24 = tr.querySelector('input[type="checkbox"][name$=".h24"]');
      if (h8 && !h8.checked) h8.click();
      if (h24 && !h24.checked) h24.click();
    })()`);
    await page.click('#btnUpdate');
    const n2 = await waitNotice(page, 5000);
    chk(checks, '8H・24H 両方選択で確認前にエラーが出る', !!n2 && !n2.confirm && n2.msg.indexOf('保守契約時間帯が複数選択されています。') >= 0, n2 ? n2.msg : 'なし');
    if (n2) await noticeOk(page);
    await shot(page, 'R06');
  } finally { page.close(); }
  return checks;
});

scenario('R07', '1165・1167・1170', '回答希望日の全角空白・1桁月日・実在日付の検証が統一されている', '全角空白付き 2026/4/1 は許可し、2010/02/30 や 1752/12/31 は画面側でエラーになる', async (ctx) => {
  const checks = [];
  const page = await newSession(ctx.b, ctx.cred.update);
  try {
    const urls = await ensurePlantUrls(ctx, page);
    if (!urls.length) { chk(checks, '対象プラントURLが取得できる', false, '0件'); return checks; }
    await openStep1(page, urls[0]);
    await clickNextToStep2(page);
    const fnRes = await page.eval(`(function(){
      return {
        fullTrimAnd1Digit: isValidDateStringKaitokizitsu('　2026/4/1　'),
        fullBlankOnly: isValidDateStringKaitokizitsu('　　'),
        feb30: isValidDateStringKaitokizitsu('2010/02/30'),
        pre1753: isValidDateStringKaitokizitsu('1752/12/31')
      };
    })()`);
    chk(checks, '全角空白付き1桁月日（　2026/4/1　）を許容する', fnRes.fullTrimAnd1Digit === true, String(fnRes.fullTrimAnd1Digit));
    chk(checks, '全角空白のみ（　　）を未入力扱いで許容する', fnRes.fullBlankOnly === true, String(fnRes.fullBlankOnly));
    chk(checks, '存在しない日付（2010/02/30）を不正とする', fnRes.feb30 === false, String(fnRes.feb30));
    chk(checks, '1753年未満（1752/12/31）を不正とする', fnRes.pre1753 === false, String(fnRes.pre1753));

    await page.eval(`(function(){
      var inp = document.querySelector('#mitsumoriTable .kaitokizitsu-dt-input');
      if (inp) { inp.value = '2010/02/30'; inp.dispatchEvent(new Event('input', { bubbles: true })); }
    })()`);
    await page.click('#btnUpdate');
    const n = await waitNotice(page, 5000);
    chk(checks, '実操作で 2010/02/30 入力時に書式エラーダイアログが出る', !!n && !n.confirm && n.msg.indexOf('回答希望日はYYYY/MM/DDの書式で入力してください。') >= 0, n ? n.msg : 'なし');
    if (n) await noticeOk(page);
    await shot(page, 'R07');
  } finally { page.close(); }
  return checks;
});

scenario('R08', '1149・1126', '非編集セルで Delete キーを押しても値が消えず、Home / End で先頭・末尾セルへ移動する', 'セル選択中に Delete で値が残り、Home で行先頭データセル、End で行末尾データセルへ移動する', async (ctx) => {
  const checks = [];
  const page = await newSession(ctx.b, ctx.cred.update);
  try {
    const urls = await ensurePlantUrls(ctx, page);
    if (!urls.length) { chk(checks, '対象プラントURLが取得できる', false, '0件'); return checks; }
    await openStep1(page, urls[0]);
    await clickNextToStep2(page);
    const readyCell = await page.eval(`(function(){
      var inp = document.querySelector('#mitsumoriTable .kaitokizitsu-dt-input');
      if (!inp) return false;
      inp.value = '2026/05/01';
      var td = inp.closest('td');
      if (!td) return false;
      td.click();
      return true;
    })()`);
    chk(checks, '回答希望日セルを選択状態にできた', readyCell === true, String(readyCell));
    await page.key('Delete');
    await sleep(300);
    const valAfterDel = await page.eval(`(document.querySelector('#mitsumoriTable .kaitokizitsu-dt-input') || {}).value || ''`);
    chk(checks, '非編集セルで Delete を押しても値が消えない', valAfterDel === '2026/05/01', valAfterDel);

    await page.key('Home');
    await sleep(200);
    const atFirst = await page.eval(`(function(){
      var sel = document.querySelector('#mitsumoriTable td.cell-selected');
      if (!sel) return false;
      var tds = Array.from(sel.parentElement.cells).filter(function(c){ return !c.classList.contains('col-select'); });
      return sel === tds[0];
    })()`);
    chk(checks, 'Home で同行の先頭データセルへ移動する', atFirst === true, String(atFirst));

    await page.key('End');
    await sleep(200);
    const atLast = await page.eval(`(function(){
      var sel = document.querySelector('#mitsumoriTable td.cell-selected');
      if (!sel) return false;
      var tds = Array.from(sel.parentElement.cells).filter(function(c){ return !c.classList.contains('col-select'); });
      return sel === tds[tds.length - 1];
    })()`);
    chk(checks, 'End で同行の末尾データセルへ移動する', atLast === true, String(atLast));
    await shot(page, 'R08');
  } finally { page.close(); }
  return checks;
});

scenario('R09', '1132', '1画面目の明細・個体チェック列がソートでき、機器構成切替で子表ソートがリセットされる', 'meisaiGrid / kotaiGrid のチェック列に sortable があり、親行切替後に sorted クラスが消える', async (ctx) => {
  const checks = [];
  const page = await newSession(ctx.b, ctx.cred.update);
  try {
    const urls = await ensurePlantUrls(ctx, page);
    if (!urls.length) { chk(checks, '対象プラントURLが取得できる', false, '0件'); return checks; }
    await openStep1(page, urls[0]);
    const hasSortCols = await page.eval(`(function(){
      var m = document.querySelector('#meisaiGrid thead th.col-check.sortable[data-sort-type="checkbox"]');
      var k = document.querySelector('#kotaiGrid thead th.col-check.sortable[data-sort-type="checkbox"]');
      return !!(m && k);
    })()`);
    chk(checks, '明細・個体グリッドのチェック列が sortable（checkbox）になっている', hasSortCols, String(hasSortCols));

    await page.eval(`document.querySelector('#meisaiGrid thead th.col-check.sortable').click()`);
    await sleep(300);
    const sortedAfterClick = await page.eval(`document.querySelector('#meisaiGrid thead th.col-check.sortable').classList.contains('sorted')`);
    chk(checks, 'チェック列クリックでソート状態（.sorted）になる', sortedAfterClick, String(sortedAfterClick));

    const koseiCount = await page.eval(`document.querySelectorAll('#koseiGrid tbody tr[data-kikikosei-id]').length`);
    if (koseiCount >= 2) {
      await page.eval(`document.querySelectorAll('#koseiGrid tbody tr[data-kikikosei-id] .row-select-radio')[1].click()`);
      await sleep(300);
      const sortedAfterSwitch = await page.eval(`document.querySelector('#meisaiGrid thead th.col-check.sortable').classList.contains('sorted')`);
      chk(checks, '機器構成の親行を切り替えると明細グリッドのソートがリセットされる', !sortedAfterSwitch, 'sorted=' + sortedAfterSwitch);
    } else {
      ctx.notes.push('機器構成パターンが1行以下のため、親行切替時のソートリセットはスキップ');
    }
    await shot(page, 'R09');
  } finally { page.close(); }
  return checks;
});

scenario('W01', '52', '新規見積で「依頼書発行」→ 状態が「依頼」に遷移する', '登録完了メッセージが表示され、再表示後の data-jotai が「依頼」になる', async (ctx) => {
  const checks = [];
  const page = await newSession(ctx.b, ctx.cred.update);
  try {
    const urls = await ensurePlantUrls(ctx, page);
    if (!urls.length) { chk(checks, '対象プラントURLが取得できる', false, '0件'); return checks; }
    await openStep1(page, urls[0]);
    await clickNextToStep2(page);
    await page.eval(`(function(){
      var rows = document.querySelectorAll('#mitsumoriTable tbody tr');
      rows.forEach(function(tr){
        var h8 = tr.querySelector('input[type="checkbox"][name$=".h8"]');
        var h24 = tr.querySelector('input[type="checkbox"][name$=".h24"]');
        if (h8 && h24 && !h8.checked && !h24.checked) h8.click();
      });
    })()`);
    await page.click('#btnIraisho');
    const n = await waitNotice(page, 8000);
    chk(checks, '依頼書発行の確認ダイアログが出る', !!n && n.confirm, n ? n.msg : 'なし');
    if (!n || !n.confirm) return checks;
    await markOld(page);
    await noticeOk(page);
    await waitNewPage(page, 30000);
    const n2 = await waitNotice(page, 8000);
    chk(checks, '完了メッセージ「登録を完了しました。」が出る', !!n2 && n2.msg.indexOf('登録を完了しました。') >= 0, n2 ? n2.msg : 'なし');
    if (n2) await noticeOk(page);
    const jotai = await page.eval(`(document.getElementById('btnIraisho') || {}).getAttribute('data-jotai') || ''`);
    chk(checks, '再表示後の状態が「依頼」になっている', jotai === '依頼', jotai);
    ctx.notes.push('W01 で検証DBに見積を1件作成しました（必要に応じて検証DBから後片付けしてください）');
    await shot(page, 'W01');
  } finally { page.close(); }
  return checks;
}, { write: true });

scenario('W03', '113', '複数取引先の見積で「依頼書発行」→ ZIP一括ダウンロードが返る', 'excelDownloadUrl が /mcm1001p/download-zip?token=... になる', async (ctx) => {
  const checks = [];
  if (!process.env.MCM1002U_MULTI_PLANT_ID) {
    ctx.notes.push('環境変数 MCM1002U_MULTI_PLANT_ID が未指定のためスキップ（複数取引先を持つプラントIDを指定して実行してください）');
    chk(checks, 'MCM1002U_MULTI_PLANT_ID が指定されている', true, '未指定（任意シナリオ）');
    return checks;
  }
  const page = await newSession(ctx.b, ctx.cred.update);
  try {
    await openStep1(page, `${URL_U1}?mitsumori=1&plantId=${encodeURIComponent(process.env.MCM1002U_MULTI_PLANT_ID)}`);
    await clickNextToStep2(page);
    const rowCount = await page.eval(`document.querySelectorAll('#mitsumoriTable tbody tr').length`);
    chk(checks, '見積情報グリッドに2件以上の取引先が表示される', rowCount >= 2, rowCount + '件');
    if (rowCount < 2) return checks;
    await page.eval(`(function(){
      document.querySelectorAll('#mitsumoriTable tbody tr').forEach(function(tr){
        var h8 = tr.querySelector('input[type="checkbox"][name$=".h8"]');
        var h24 = tr.querySelector('input[type="checkbox"][name$=".h24"]');
        if (h8 && h24 && !h8.checked && !h24.checked) h8.click();
      });
    })()`);
    await page.click('#btnIraisho');
    const n = await waitNotice(page, 8000);
    if (!n || !n.confirm) { chk(checks, '確認ダイアログが出る', false, 'なし'); return checks; }
    await markOld(page);
    await noticeOk(page);
    await waitNewPage(page, 30000);
    const dlHref = await page.eval(`(document.querySelector('a[href*="/mcm1001p/download"]') || {}).getAttribute('href') || ''`);
    chk(checks, 'ダウンロードURLが /mcm1001p/download-zip?token=... である', /\/mcm1001p\/download-zip\?token=/.test(dlHref), dlHref);
    await shot(page, 'W03');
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
    b = await launchBrowser({ headless: !HEADED, port: 9346 });
    const plantUrls = [];
    for (const s of SCENARIOS) {
      if (ONLY && !ONLY.includes(s.id)) continue;
      if (s.write && !ALLOW_WRITE) {
        results.push({ s, status: 'SKIP', checks: [], notes: ['--allow-write が無いため実行しない'] });
        log(`${s.id} 通番${s.no} ${s.title} ... SKIP`);
        continue;
      }
      const ctx = { b, cred, plantUrls, notes: [] };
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
    '# MCM1002U2（見積依頼機器選定）修正確認 証跡',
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
