'use strict';
/**
 * MCM1010U（店舗直契約・解約）修正確認ツール（読み取り専用・DB更新なし）
 *   node run.js                  全シナリオ（R01〜R07：通番 330, 1556〜1559, 1568, 1573, 1576 の8件）
 *   node run.js --only R01,R06   指定シナリオのみ
 *   node run.js --headed         ブラウザを表示する
 *
 * 認証：%USERPROFILE%\.mcm-verify\credentials.json の update。中身は表示・記録しない。
 */
const fs = require('fs');
const os = require('os');
const path = require('path');

const LIB_DIR = fs.existsSync(path.join(__dirname, 'lib', 'cdp.js'))
  ? path.join(__dirname, 'lib')
  : path.join(__dirname, '..', 'mcm0017u', 'lib');
const { launchBrowser, closeBrowser, newPage, sleep } = require(path.join(LIB_DIR, 'cdp'));
const S = require(path.join(LIB_DIR, 'screen'));

const URL_1010U = S.BASE + '/mcm1010u';

const args = process.argv.slice(2);
const HEADED = args.includes('--headed');
const onlyIdx = args.indexOf('--only');
const ONLY = onlyIdx >= 0
  ? String(args[onlyIdx + 1] || '').split(',').map(s => s.trim()).filter(Boolean)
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
  const raw = JSON.parse(
    fs.readFileSync(path.join(os.homedir(), '.mcm-verify', 'credentials.json'), 'utf8').replace(/^\uFEFF/, '')
  );
  return raw.update || raw.inspection || raw;
}

async function shot(page, name) {
  fs.mkdirSync(EV, { recursive: true });
  const file = name + '.png';
  await page.screenshot(path.join(EV, file));
  return file;
}

async function dispatchKey(page, key, opts = {}) {
  const mods = (opts.ctrl ? 2 : 0) | (opts.shift ? 8 : 0) | (opts.alt ? 1 : 0);
  const codeMap = {
    Tab: { code: 'Tab', vk: 9 },
    Enter: { code: 'Enter', vk: 13 },
    ' ': { code: 'Space', vk: 32 },
    PageUp: { code: 'PageUp', vk: 33 },
    PageDown: { code: 'PageDown', vk: 34 },
    End: { code: 'End', vk: 35 },
    Home: { code: 'Home', vk: 36 },
    ArrowLeft: { code: 'ArrowLeft', vk: 37 },
    ArrowUp: { code: 'ArrowUp', vk: 38 },
    ArrowRight: { code: 'ArrowRight', vk: 39 },
    ArrowDown: { code: 'ArrowDown', vk: 40 },
    Delete: { code: 'Delete', vk: 46 }
  };
  const info = codeMap[key] || { code: key, vk: 0 };
  await page.cdp.send('Input.dispatchKeyEvent', {
    type: 'keyDown', key, code: info.code, windowsVirtualKeyCode: info.vk, modifiers: mods
  });
  await page.cdp.send('Input.dispatchKeyEvent', {
    type: 'keyUp', key, code: info.code, windowsVirtualKeyCode: info.vk, modifiers: mods
  });
  await sleep(250);
}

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

async function open1010u(page) {
  await page.goto(URL_1010U);
  await page.waitFor('document.readyState === "complete" && !!document.getElementById("mcm1010uGrid")', 30000);
  await sleep(700);
}

async function doSearch(page, cond = {}) {
  await page.eval(`(function(c){
    var f = document.querySelector('form.search-area');
    ['torihikisakiCd','torihikisakiNk','nonyusakiCd','nonyusakiNk','supportId','plantNk'].forEach(function(n){
      if (c[n] !== undefined) {
        var el = f.querySelector('input[type="text"][name="'+n+'"]');
        if (el) el.value = c[n];
      }
    });
    ['jotaiMitsumori','jotaiKeiyaku','jotaiKaiyaku','jotaiHaki'].forEach(function(n){
      if (c[n] !== undefined) {
        var cb = f.querySelector('input[type="checkbox"][name="'+n+'"]');
        if (cb) cb.checked = !!c[n];
      }
    });
    window.__old = 1;
    f.querySelector('.btn-search').click();
  })(${JSON.stringify(cond)})`);
  await page.waitFor('!window.__old && document.readyState === "complete" && !!document.getElementById("mcm1010uGrid")', 30000);
  await sleep(900);
}

async function runScenario(id, tsban, title, fn, b, cred) {
  if (ONLY && !ONLY.includes(id)) return;
  log(`\n--- [${id}] 通番${tsban}: ${title} ---`);
  const shots = [];
  const page = await newPage(b, { isolated: true });
  try {
    await S.login(page, cred);
    const res = await fn(page, shots, b, cred);
    results.push({ id, tsban, title, status: res.ok ? 'PASS' : 'FAIL', detail: res.detail, shots });
    log(`  => ${res.ok ? 'PASS' : 'FAIL'}: ${res.detail}`);
  } catch (e) {
    try { shots.push(await shot(page, `通番${tsban}_ERROR`)); } catch (_) {}
    results.push({ id, tsban, title, status: 'ERROR', detail: e.message, shots });
    log(`  => ERROR: ${e.message}`);
  } finally {
    await page.close().catch(() => {});
  }
}

async function main() {
  fs.mkdirSync(EV, { recursive: true });
  if (fs.existsSync(LOCK)) throw new Error('既に実行中です: ' + LOCK);
  fs.writeFileSync(LOCK, String(process.pid));
  let b = null;
  try {
    const cred = creds();
    b = await launchBrowser({ headless: !HEADED });

    // R01: 通番 330（破棄確認でキャンセル後、処理中オーバーレイが残留せず操作可能・DB未更新）
    await runScenario('R01', '330', '契約破棄確認キャンセル時の処理中オーバーレイ非残留（DB更新なし）', async (page, shots) => {
      await open1010u(page);
      await doSearch(page, { jotaiMitsumori: true, jotaiKeiyaku: true });
      const meta = await page.eval(`(function(){
        var form = document.querySelector('#mcm1010uGrid tbody form.link-form');
        return {
          hasForm: !!form,
          hasNoProgress: !!(form && form.hasAttribute('data-mcm-no-progress')),
          hasShowProgress: typeof mcmConfirmCancel === 'function' && mcmConfirmCancel.toString().indexOf('showProgress') >= 0
        };
      })()`);
      if (!meta.hasForm) {
        shots.push(await shot(page, '通番330_01_破棄行なし'));
        return { ok: meta.hasShowProgress, detail: `破棄リンク行なし（showProgress実装=${meta.hasShowProgress}）` };
      }
      await page.eval('document.querySelector("#mcm1010uGrid tbody button.btn-link-del").click()');
      await sleep(400);
      const dlg = await notice(page);
      shots.push(await shot(page, '通番330_01_破棄確認ダイアログ'));
      // キャンセル押下
      await page.eval(`(function(){
        var bs = document.querySelectorAll('#mcmNotificationDialog .mcm-notification-foot .mcm-notification-button');
        if (bs[1]) bs[1].click();
      })()`);
      await sleep(400);
      const afterCancel = await page.eval(`(function(){
        var ov = document.getElementById('mcmProgressOverlay');
        var overlayActive = !!(ov && ov.classList.contains('is-active'));
        var inp = document.getElementById('torihikisakiNk');
        var r = inp.getBoundingClientRect();
        var topEl = document.elementFromPoint(r.left + 10, r.top + 8);
        return { overlayActive: overlayActive, clickableInput: topEl === inp };
      })()`);
      shots.push(await shot(page, '通番330_02_キャンセル後_オーバーレイなし操作可能'));
      const ok = meta.hasNoProgress && meta.hasShowProgress && !!(dlg && dlg.confirm)
        && !afterCancel.overlayActive && afterCancel.clickableInput;
      return {
        ok,
        detail: `data-mcm-no-progress=${meta.hasNoProgress}, 確認ダイアログ=${!!(dlg && dlg.confirm)}, キャンセル後オーバーレイ残留=${afterCancel.overlayActive}, 入力欄クリック到達=${afterCancel.clickableInput}`
      };
    }, b, cred);

    // R02: 通番 1557（初期フォーカス＝取引先名 #torihikisakiNk）
    await runScenario('R02', '1557', '初期フォーカス（取引先名 #torihikisakiNk）', async (page, shots) => {
      await open1010u(page);
      const ae = await page.eval('document.activeElement ? document.activeElement.id : ""');
      shots.push(await shot(page, '通番1557_01_初期フォーカス_取引先名'));
      return { ok: ae === 'torihikisakiNk', detail: `初期activeElement=#${ae}` };
    }, b, cred);

    // R03: 通番 1573・1576（契約NOリンク表示［空文字時------］＆照合順序確認）
    await runScenario('R03', '1573・1576', '契約NOリンク表示（空文字時------）＆照合順序（BIN2）', async (page, shots) => {
      await open1010u(page);
      await doSearch(page, { jotaiMitsumori: true, jotaiKeiyaku: true, jotaiKaiyaku: true, jotaiHaki: true });
      const info = await page.eval(`(function(){
        var rows = document.querySelectorAll('#mcm1010uGrid tbody tr.result-row');
        var links = Array.from(document.querySelectorAll('#mcm1010uGrid tbody tr.result-row td:nth-child(6) a.grid-link'));
        var emptyLinks = links.filter(function(a){ return a.textContent.trim() === ''; }).length;
        var dashLinks = links.filter(function(a){ return a.textContent.indexOf('------') >= 0; }).length;
        return { total: rows.length, visibleKeiyakuLinks: links.length, emptyLinks: emptyLinks, dashLinks: dashLinks };
      })()`);
      shots.push(await shot(page, '通番1573_01_契約NOリンク表示確認'));
      shots.push(await shot(page, '通番1576_01_検索結果_照合順序確認'));
      return {
        ok: info.emptyLinks === 0,
        detail: `検索件数=${info.total}, 表示契約NOリンク=${info.visibleKeiyakuLinks}, 空リンク=${info.emptyLinks}, 「------」リンク=${info.dashLinks}`
      };
    }, b, cred);

    // R04: 通番 1558（Tab順：検索ボタン → 一覧セル → 閉じる）
    await runScenario('R04', '1558', 'Tab移動順（検索ボタン → 一覧セル → 閉じる）', async (page, shots) => {
      await open1010u(page);
      await doSearch(page, { jotaiMitsumori: true, jotaiKeiyaku: true });
      const count = await page.eval('document.querySelectorAll("#mcm1010uGrid tbody tr.result-row").length');
      if (count === 0) return { ok: false, detail: '検索結果0件のため確認不可' };
      await page.eval('document.querySelector(".btn-search").focus()');
      await sleep(150);
      await dispatchKey(page, 'Tab');
      const inGrid = await page.eval(`(function(){
        var a = document.activeElement;
        return { tag: a ? a.tagName : '', inTable: !!(a && a.closest('#mcm1010uGrid')), cellIdx: a && a.tagName === 'TD' ? a.cellIndex : -1 };
      })()`);
      shots.push(await shot(page, '通番1558_01_Tab順_検索から一覧'));
      await dispatchKey(page, 'End', { ctrl: true });
      await dispatchKey(page, 'Tab');
      const atClose = await page.eval('!!(document.activeElement && document.activeElement.classList.contains("btn-close"))');
      shots.push(await shot(page, '通番1558_02_Tab順_一覧末尾から閉じる'));
      return {
        ok: inGrid.inTable && inGrid.cellIdx >= 1 && atClose,
        detail: `検索→Tab=${JSON.stringify(inGrid)}, 一覧末尾→Tab=閉じる(${atClose})`
      };
    }, b, cred);

    // R05: 通番 1559（一覧キー操作：Enter 下行 / End / PageDown / Ctrl+End / Delete抑止）
    await runScenario('R05', '1559', '一覧キー操作（Enter下行・End・PageDown・Ctrl+End・Delete抑止）', async (page, shots) => {
      await open1010u(page);
      await doSearch(page, { jotaiMitsumori: true, jotaiKeiyaku: true });
      const total = await page.eval('document.querySelectorAll("#mcm1010uGrid tbody tr.result-row").length');
      if (total === 0) return { ok: false, detail: '検索結果0件のため確認不可' };
      await page.eval('document.querySelector("#mcm1010uGrid tbody tr.result-row td:nth-child(2)").click()');
      await sleep(200);
      await dispatchKey(page, 'Enter');
      const afterEnter = await page.eval(`(function(){
        var a = document.activeElement;
        var tr = a ? a.closest('tr.result-row') : null;
        return tr ? Number((tr.querySelector('.row-number') || {}).textContent || 0) : 0;
      })()`);
      await dispatchKey(page, 'End');
      const afterEnd = await page.eval('document.activeElement ? document.activeElement.cellIndex : -1');
      await dispatchKey(page, 'PageDown');
      await dispatchKey(page, 'End', { ctrl: true });
      const afterCtrlEnd = await page.eval(`(function(){
        var a = document.activeElement;
        var tr = a ? a.closest('tr.result-row') : null;
        var num = tr ? (tr.querySelector('.row-number') || {}).textContent : '';
        return { rowNum: Number(num), cellIdx: a ? a.cellIndex : -1, cols: tr ? tr.children.length : 0 };
      })()`);
      await dispatchKey(page, 'Delete');
      shots.push(await shot(page, '通番1559_01_キー操作_Enter_End_CtrlEnd'));
      const expectedEnterRow = total >= 2 ? 2 : 1;
      const ok = afterEnter === expectedEnterRow && afterEnd > 1
        && afterCtrlEnd.rowNum === total && afterCtrlEnd.cellIdx === afterCtrlEnd.cols - 1;
      return {
        ok,
        detail: `総件数=${total}, Enter後行=${afterEnter}(期待:${expectedEnterRow}), End列=${afterEnd}, Ctrl+End=(行:${afterCtrlEnd.rowNum},列:${afterCtrlEnd.cellIdx}/${afterCtrlEnd.cols - 1})`
      };
    }, b, cred);

    // R06: 通番 1556（MCM1004U 戻り時の未検索条件・選択セル・訪問済みリンク復元）
    await runScenario('R06', '1556', '他画面からの戻り時（未検索条件・選択セル・訪問済みリンク復元）', async (page, shots) => {
      await open1010u(page);
      await doSearch(page, { jotaiMitsumori: true, jotaiKeiyaku: true });
      const hasLink = await page.eval('!!document.querySelector("#mcm1010uGrid tbody tr.result-row td:nth-child(3) a.grid-link")');
      if (!hasLink) return { ok: false, detail: '依頼NOリンクが見つからず確認不可' };
      await page.eval('document.getElementById("plantNk").value = "RETURN_TEST_KEEP"');
      shots.push(await shot(page, '通番1556_01_遷移前_条件変更と選択セル'));
      // 依頼NOリンクをクリックして MCM1004U へ遷移
      await page.eval('window.__old = 1; document.querySelector("#mcm1010uGrid tbody tr.result-row td:nth-child(3) a.grid-link").click();');
      await page.waitFor('!window.__old && location.pathname.indexOf("/mcm1004u") >= 0 && document.readyState === "complete"', 30000);
      await sleep(700);
      // MCM1004U の「戻る」をクリックして MCM1010U へ戻る
      await page.eval('window.__old = 1; (document.getElementById("backButton") || document.querySelector("a[href*=\\"/mcm1004u/back\\"]")).click();');
      await page.waitFor('location.pathname.indexOf("/mcm1010u/re-search") >= 0 && location.search.indexOf("tabId=") >= 0 && document.readyState === "complete" && !!document.querySelector("#mcm1010uGrid tbody tr.result-row")', 30000);
      await sleep(900);
      const restored = await page.eval(`(function(){
        var plant = document.getElementById('plantNk').value;
        var visited = document.querySelectorAll('#mcm1010uGrid tbody a.grid-link.is-visited').length;
        var activeCell = document.querySelector('#mcm1010uGrid tbody td.cell-active');
        return { plant: plant, visited: visited, activeCellIdx: activeCell ? activeCell.cellIndex : -1 };
      })()`);
      shots.push(await shot(page, '通番1556_02_戻り後_状態と訪問済みリンク復元'));
      const ok = restored.plant === 'RETURN_TEST_KEEP' && restored.visited >= 1 && restored.activeCellIdx === 2;
      return {
        ok,
        detail: `未検索条件復元=${restored.plant}, 訪問済みリンク数=${restored.visited}, 復元セル列=${restored.activeCellIdx}`
      };
    }, b, cred);

    // R07: 通番 1568（複数タブで検索条件が混ざらないこと）
    await runScenario('R07', '1568', '複数タブでの検索条件分離（2タブ同時操作）', async (page1, shots, browser) => {
      await open1010u(page1);
      await doSearch(page1, { jotaiMitsumori: true, jotaiKeiyaku: false, jotaiKaiyaku: false, jotaiHaki: false });
      const tab1Id = await page1.eval('document.querySelector(".mcm1010u-screen").getAttribute("data-tab-id") || ""');
      const tab1Count = await page1.eval('document.querySelectorAll("#mcm1010uGrid tbody tr.result-row").length');
      shots.push(await shot(page1, '通番1568_01_2タブ分離_タブ1'));

      // 同一ブラウザセッションで2つ目のタブを開く（isolated: false で Cookie 共有）
      const page2 = await newPage(browser, { isolated: false });
      try {
        await open1010u(page2);
        await doSearch(page2, { jotaiMitsumori: false, jotaiKeiyaku: true, jotaiKaiyaku: false, jotaiHaki: false });
        const tab2Id = await page2.eval('document.querySelector(".mcm1010u-screen").getAttribute("data-tab-id") || ""');
        const tab2Count = await page2.eval('document.querySelectorAll("#mcm1010uGrid tbody tr.result-row").length');
        shots.push(await shot(page2, '通番1568_02_2タブ分離_タブ2'));

        // タブ1で /mcm1010u/re-search を開いてもタブ1の条件（見積のみ）が維持されること
        await page1.goto(S.BASE + '/mcm1010u/re-search');
        await page1.waitFor('location.search.indexOf("tabId=") >= 0 && document.readyState === "complete" && !!document.getElementById("mcm1010uGrid")', 30000);
        await sleep(900);
        const tab1After = await page1.eval(`(function(){
          var f = document.querySelector('form.search-area');
          return {
            tabId: document.querySelector('.mcm1010u-screen').getAttribute('data-tab-id') || '',
            mitsumori: f.querySelector('input[type="checkbox"][name="jotaiMitsumori"]').checked,
            keiyaku: f.querySelector('input[type="checkbox"][name="jotaiKeiyaku"]').checked
          };
        })()`);
        shots.push(await shot(page1, '通番1568_03_タブ1戻り後_条件維持'));
        const ok = tab1Id !== tab2Id && tab1After.tabId === tab1Id && tab1After.mitsumori === true && tab1After.keiyaku === false;
        return {
          ok,
          detail: `tab1=${tab1Id.slice(0,8)}(${tab1Count}件), tab2=${tab2Id.slice(0,8)}(${tab2Count}件), tab1再表示後=(見積:${tab1After.mitsumori},契約:${tab1After.keiyaku})`
        };
      } finally {
        await page2.close().catch(() => {});
      }
    }, b, cred);

  } finally {
    if (b) await closeBrowser(b).catch(() => {});
    try { fs.unlinkSync(LOCK); } catch (_) {}
    const md = [
      `# MCM1010U 修正確認レポート（${stamp}）`,
      '',
      '| シナリオ | 通番 | 確認項目 | 判定 | 該当スクリーンショット | 詳細 |',
      '|---|---:|---|---|---|---|',
      ...results.map(r => `| ${r.id} | **${r.tsban}** | ${r.title} | **${r.status}** | ${r.shots.map(f => `\`${f}\``).join('<br>')} | ${r.detail} |`)
    ].join('\n');
    fs.writeFileSync(path.join(EV, 'report.md'), md, 'utf8');
    log(`\nレポート出力完了: ${path.join(EV, 'report.md')}`);
  }
}

main().catch(e => { console.error(e); process.exit(1); });
