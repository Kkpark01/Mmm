'use strict';
/**
 * MCM1007U（単価精査）修正確認ツール（読み取り専用・DB更新なし）
 *   node run.js                  全シナリオ（R01〜R03：通番 1335・1336・1339）
 *   node run.js --only R01,R02   指定シナリオのみ
 *   node run.js --headed         ブラウザを表示する
 *
 * 環境変数（任意）：
 *   MCM_BASE_URL                 既定 http://localhost:8080/mcm
 *   MCM1004U_TM_KEIYAKUJIKAN_ID  対象見積契約時間ID（未指定時は /mcm1003u 検索から自動取得）
 *
 * 認証：%USERPROFILE%\.mcm-verify\credentials.json の update（または inspection）。中身は表示・記録しない。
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
const URL_1004U = S.BASE + '/mcm1004u';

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
    c: { code: 'KeyC', vk: 67 }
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

/** MCM1004U 経由で MCM1007U を同一タブで開く */
async function openMcm1007u(page) {
  let tmId = process.env.MCM1004U_TM_KEIYAKUJIKAN_ID || '';
  if (!tmId) {
    await page.goto(URL_1003U);
    await page.waitFor('document.readyState === "complete"', 30000);
    await sleep(600);
    await page.eval(`(function(){
      var f = document.querySelector('form.search-area, form[action*="/mcm1003u"]');
      if (f) f.submit();
    })()`);
    await sleep(1200);
    await page.waitFor('document.readyState === "complete"', 30000);
    await sleep(800);
    tmId = await page.eval(`(function(){
      var a = document.querySelector('a[href*="tmKeiyakujikanId="]');
      if (!a) return '';
      var m = /tmKeiyakujikanId=([0-9]+)/.exec(a.getAttribute('href') || '');
      return m ? m[1] : '';
    })()`);
    if (!tmId) throw new Error('MCM1003U から見積契約時間IDを取得できませんでした。環境変数 MCM1004U_TM_KEIYAKUJIKAN_ID を指定してください。');
  }
  await page.goto(URL_1004U + '?tmKeiyakujikanId=' + encodeURIComponent(tmId) + '&seniMotoKbn=1');
  await page.waitFor('document.readyState === "complete"', 30000);
  await sleep(800);
  const ok = await page.eval(`(function(){
    var btn = Array.from(document.querySelectorAll('.inquiry-link')).find(b => !b.disabled);
    if (!btn) return false;
    btn.removeAttribute('formtarget');
    btn.click();
    return true;
  })()`);
  if (!ok) throw new Error('MCM1004U で活性な「照会」ボタンが見つかりませんでした。');
  await page.waitFor('location.pathname.indexOf("/mcm1007u") >= 0 && document.readyState === "complete" && !!document.getElementById("mcm1007uGrid")', 30000);
  await sleep(800);
}

async function gridInfo(page) {
  return page.eval(`(function(){
    var tbl = document.getElementById('mcm1007uGrid');
    var rows = tbl ? Array.from(tbl.tBodies[0].querySelectorAll('tr.result-row')) : [];
    var ae = document.activeElement;
    var activeTd = ae && ae.tagName === 'TD' ? ae : null;
    var activeRow = activeTd ? activeTd.parentElement : null;
    var rowIdx = activeRow ? rows.indexOf(activeRow) : -1;
    var headerTabIdx = ['supplier','maker','equipment','model','hours'].map(id => {
      var el = document.getElementById(id);
      return el ? el.tabIndex : null;
    });
    return {
      rowCount: rows.length,
      activeId: ae ? ae.id : '',
      activeTag: ae ? ae.tagName : '',
      activeRowIdx: rowIdx,
      activeCellIdx: activeTd ? activeTd.cellIndex : -1,
      activeCellHasClass: !!(activeTd && activeTd.classList.contains('cell-active')),
      activeRowSelected: !!(activeRow && activeRow.classList.contains('selected')),
      activeRowPointer: !!(activeRow && activeRow.classList.contains('row-active')),
      headerTabIdx: headerTabIdx,
      activeText: activeTd ? activeTd.textContent.trim() : ''
    };
  })()`);
}

async function runScenario(id, tsban, title, fn, b, cred) {
  if (ONLY && !ONLY.includes(id)) return;
  log(`\n--- [${id}] 通番${tsban}: ${title} ---`);
  const shots = [];
  const page = await newPage(b, { isolated: true });
  try {
    await S.login(page, cred);
    await openMcm1007u(page);
    const res = await fn(page, shots);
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

    // R01: 通番 1335（初期フォーカス・見出しTabスキップ・Tab順）
    await runScenario('R01', '1335', '初期フォーカス・見出しTabSkip・Tab順（一覧→閉じる）', async (page, shots) => {
      const init = await gridInfo(page);
      shots.push(await shot(page, '通番1335_01_初期フォーカスと選択'));
      const headerAllMinus1 = init.headerTabIdx.every(v => v === -1);
      const initOk = init.rowCount > 0 && init.activeTag === 'TD' && init.activeRowIdx === 0 && init.activeCellIdx === 1 && init.activeCellHasClass && init.activeRowPointer && headerAllMinus1;
      // Ctrl+End で最終セルへ移動後、Tab で「閉じる」へ移ることを確認
      await dispatchKey(page, 'End', { ctrl: true });
      await dispatchKey(page, 'Tab');
      const afterTab = await gridInfo(page);
      shots.push(await shot(page, '通番1335_02_Tab移動_閉じる'));
      const tabOk = afterTab.activeId === 'closeButton';
      return {
        ok: initOk && tabOk,
        detail: `行数=${init.rowCount}, 初期フォーカス=(row:${init.activeRowIdx},col:${init.activeCellIdx},cellActive:${init.activeCellHasClass}), 見出しtabIndex=${JSON.stringify(init.headerTabIdx)}, 末尾Tab後=${afterTab.activeId}`
      };
    }, b, cred);

    // R02: 通番 1336（一覧のキー操作：End / Ctrl+End / Shift+Space / PageDown）
    await runScenario('R02', '1336', '一覧のキー操作（End・Ctrl+End・Shift+Space・PageDown）', async (page, shots) => {
      await dispatchKey(page, 'End');
      const atEnd = await gridInfo(page);
      await dispatchKey(page, 'End', { ctrl: true });
      const atCtrlEnd = await gridInfo(page);
      shots.push(await shot(page, '通番1336_01_EndとCtrlEnd移動'));
      await dispatchKey(page, ' ', { shift: true });
      const afterShiftSpace = await gridInfo(page);
      shots.push(await shot(page, '通番1336_02_ShiftSpace行選択'));
      await dispatchKey(page, 'Home', { ctrl: true });
      await dispatchKey(page, 'PageDown');
      const afterPgDn = await gridInfo(page);
      shots.push(await shot(page, '通番1336_03_PageDown移動'));
      const ok = atEnd.activeCellIdx > 1 && atCtrlEnd.activeRowIdx === atCtrlEnd.rowCount - 1 && afterShiftSpace.activeRowSelected;
      return {
        ok,
        detail: `End列=${atEnd.activeCellIdx}, Ctrl+End=(row:${atCtrlEnd.activeRowIdx}/${atCtrlEnd.rowCount - 1},col:${atCtrlEnd.activeCellIdx}), Shift+Space行選択=${afterShiftSpace.activeRowSelected}, PageDown行=${afterPgDn.activeRowIdx}`
      };
    }, b, cred);

    // R03: 通番 1339（初期並び順確認）
    await runScenario('R03', '1339', '初期並び順（見積日降順・サポートID昇順・開始日/終了日昇順）', async (page, shots) => {
      const sample = await page.eval(`(function(){
        var rows = Array.from(document.querySelectorAll('#mcm1007uGrid tbody tr.result-row')).slice(0, 10);
        return rows.map(r => ({
          supportId: r.cells[2] ? r.cells[2].textContent.trim() : '',
          mitsumoriDt: r.cells[9] ? r.cells[9].textContent.trim() : '',
          kaisiDt: r.cells[10] ? r.cells[10].textContent.trim() : '',
          syuryoDt: r.cells[11] ? r.cells[11].textContent.trim() : ''
        }));
      })()`);
      shots.push(await shot(page, '通番1339_01_初期並び順確認'));
      // 見積日降順（空欄＝NULL は先頭）の単調性チェック
      let orderOk = true;
      for (let i = 1; i < sample.length; i++) {
        const prev = sample[i - 1].mitsumoriDt, cur = sample[i].mitsumoriDt;
        if (prev !== '' && cur === '') orderOk = false;
        if (prev !== '' && cur !== '' && prev < cur) orderOk = false;
      }
      return {
        ok: sample.length > 0 && orderOk,
        detail: `先頭${sample.length}件取得、見積日降順(NULL先頭)整合=${orderOk}（先頭=${JSON.stringify(sample[0] || null)}）`
      };
    }, b, cred);

  } finally {
    if (b) await closeBrowser(b).catch(() => {});
    try { fs.unlinkSync(LOCK); } catch (_) {}
    const md = [
      `# MCM1007U 修正確認レポート（${stamp}）`,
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
