'use strict';
/**
 * MCM0017U（取引先マスタ）の画面操作の部品。
 * セレクタ・文言は mcm-web の templates/mcm0017u/index.html に合わせている。
 *   グリッド：#parentGrid（取引先）・#child1Grid（取引先窓口）・#child2Grid（取引先保守時間）
 *   ボタン：#btnDeleteParent・#btnDeleteChild1・#btnDeleteChild2・#btnUpdate
 *   ダイアログ：#confirmDialogOverlay（#confirmOk／#confirmCancel）・#miniDialogOverlay（#miniDialogTitle／#miniDialogMsg／#miniDialogOk）
 *   セルの編集：1回目の押下で選択（入力欄の readonly を外して待機）、文字の入力で上書き開始、2回目の押下で編集開始
 */
const { sleep } = require('./cdp');

const BASE = process.env.MCM_BASE_URL || 'http://localhost:8080/mcm';
const SCREEN_URL = BASE + '/mcm0017u';

async function login(page, cred) {
  await page.goto(BASE + '/login');
  await page.eval(`(function(){
    document.getElementById('userId').value = ${JSON.stringify(cred.userId)};
    document.getElementById('password').value = ${JSON.stringify(cred.password)};
    document.querySelector('form[action$="/login"]').submit();
  })()`);
  await sleep(1500);
  await page.waitFor('document.readyState === "complete"', 30000);
  const url = await page.eval('location.pathname + location.search');
  if (/\/login/.test(url)) throw new Error('ログインに失敗しました（ID・パスワード・権限を確認してください）');
}

async function openScreen(page) {
  await page.goto(SCREEN_URL);
  await page.waitFor('document.getElementById("parentGrid") && document.getElementById("child1Grid") && document.getElementById("child2Grid")', 60000);
  // 列幅の初期化が終わるとグリッドが表示される（visibility:hidden が外れる）
  try { await page.waitFor('document.getElementById("parentGrid").style.visibility !== "hidden"', 20000); } catch (e) { /* 表示の印が無くても続ける */ }
  await sleep(1500);
}

/** 画面内のダイアログの状態 */
async function dialogState(page) {
  return page.eval(`(function(){
    function vis(id){var e=document.getElementById(id);return !!(e&&e.style.display==='flex');}
    var iw=document.getElementById('miniIconWarn'), ii=document.getElementById('miniIconInfo');
    return {
      error: vis('miniDialogOverlay'),
      errorTitle: (document.getElementById('miniDialogTitle')||{}).textContent||'',
      errorMsg: (document.getElementById('miniDialogMsg')||{}).textContent||'',
      iconWarn: !!(iw && iw.style.display !== 'none'),
      iconInfo: !!(ii && ii.style.display !== 'none'),
      confirm: vis('confirmDialogOverlay'),
      confirmMsg: (document.getElementById('confirmMsg')||{}).textContent||'',
      active: (function(a){ if(!a) return ''; return (a.id?('#'+a.id):a.tagName) + (a.name?('['+a.name+']'):''); })(document.activeElement)
    };
  })()`);
}

async function waitDialog(page, kind, timeout = 20000) {
  const id = kind === 'confirm' ? 'confirmDialogOverlay' : 'miniDialogOverlay';
  await page.waitFor(`document.getElementById('${id}').style.display === 'flex'`, timeout);
  await sleep(300);
  return dialogState(page);
}

/** 確認かエラー（完了）のどちらかのダイアログが出るまで待つ */
async function waitAnyDialog(page, timeout = 30000) {
  await page.waitFor(`document.getElementById('confirmDialogOverlay').style.display === 'flex' || document.getElementById('miniDialogOverlay').style.display === 'flex'`, timeout);
  await sleep(300);
  return dialogState(page);
}

/** ダイアログが出ないことを確かめる（ms の間に出たら状態を返す。出なければ null） */
async function noDialogWithin(page, ms = 2500) {
  const end = Date.now() + ms;
  while (Date.now() < end) {
    const d = await dialogState(page);
    if (d.error || d.confirm) return d;
    await sleep(200);
  }
  return null;
}

async function closeErrorDialog(page) { await page.click('#miniDialogOk'); await sleep(400); }

/** 要素に目印（data-v）を付けて、その要素のセレクタを返す。見つからなければ null */
async function mark(page, jsFindElement, tag) {
  const ok = await page.eval(`(function(){
    document.querySelectorAll('[data-v="${tag}"]').forEach(function(e){e.removeAttribute('data-v');});
    var el = (function(){ ${jsFindElement} })();
    if (!el) return false; el.setAttribute('data-v', '${tag}'); return true; })()`);
  return ok ? `[data-v="${tag}"]` : null;
}

// ---- 行を探す JS（mark に渡す）
/** 取引先の行（取引先ID） */
const parentRowByIdJs = (id) => `return Array.from(document.querySelectorAll('#parentGrid tbody tr')).find(function(r){var i=r.querySelector('input[name$=".torihikisakiId"]');return r.style.display!=='none' && i && String(i.value)===${JSON.stringify(String(id))};})||null;`;
/** 取引先の行（取引先名。削除保留で隠した行は除く） */
const parentRowByNameJs = (name) => `return Array.from(document.querySelectorAll('#parentGrid tbody tr')).find(function(r){var i=r.querySelector('td.col-tori-nk input.grid-input');return r.style.display!=='none' && i && i.value===${JSON.stringify(name)};})||null;`;
/** 末尾の入力用の空行（rowStatus=added で No 以外が空） */
const blankRowJs = (grid) => `var rows=Array.from(document.querySelectorAll('${grid} tbody tr')); for (var k=rows.length-1;k>=0;k--){var r=rows[k];var s=r.querySelector('.row-status'); if(!s||s.value!=='added') continue;
  var empty=true; r.querySelectorAll('td:not(.col-no) input.grid-input, td:not(.col-no) select.grid-input').forEach(function(e){ if(e.value && String(e.value).trim()!=='') empty=false; });
  r.querySelectorAll('input.yukou-check').forEach(function(e){ if(e.checked) empty=false; }); if(empty) return r; } return null;`;
/** 子の一覧の登録済みの行（n番目、0始まり。削除保留の行・新規行は除く） */
const childRowJs = (grid, n) => `var rows=Array.from(document.querySelectorAll('${grid} tbody tr')).filter(function(r){var s=r.querySelector('.row-status');return r.style.display!=='none' && s && s.value!=='added' && s.value!=='deleted';}); return rows[${n}]||null;`;

/** 行（tr のセレクタ）の中の列（td のセレクタ）を押す */
async function clickCell(page, trSel, tdJs, tag) {
  const sel = await mark(page, `var tr=document.querySelector(${JSON.stringify(trSel)}); if(!tr) return null; ${tdJs}`, tag);
  if (!sel) throw new Error('セルが見つかりません: ' + tag);
  await page.click(sel);
  return sel;
}
const tdOf = (cls) => `return tr.querySelector('td.${cls}');`;

/** 入力欄を選んで値を入れる（1回目で選択、必要なら2回目で編集。利用者の入力と同じイベントを起こす） */
async function typeInto(page, inputSel, text) {
  const tdSel = await mark(page, `var i=document.querySelector(${JSON.stringify(inputSel)}); return i? i.closest('td') : null;`, 'type-td');
  if (!tdSel) throw new Error('入力欄が見つかりません: ' + inputSel);
  await page.click(tdSel);
  const ready = await page.eval(`(function(){var i=document.querySelector(${JSON.stringify(inputSel)}); return !!i && !i.readOnly && document.activeElement===i;})()`);
  if (!ready) { await page.click(tdSel); }
  await page.eval(`(function(){var i=document.querySelector(${JSON.stringify(inputSel)}); i.focus(); i.select();})()`);
  await page.type(text);
  return page.eval(`document.querySelector(${JSON.stringify(inputSel)}).value`);
}

/** 入力欄を空にする（選択 → 2回目の押下で編集開始 → 全選択して Backspace） */
async function clearInput(page, inputSel) {
  const tdSel = await mark(page, `var i=document.querySelector(${JSON.stringify(inputSel)}); return i? i.closest('td') : null;`, 'clear-td');
  if (!tdSel) throw new Error('入力欄が見つかりません: ' + inputSel);
  await page.click(tdSel);
  await page.click(tdSel);   // 選択中のセルをもう一度押すと編集開始（値を残したまま）
  await sleep(200);
  await page.eval(`(function(){var i=document.querySelector(${JSON.stringify(inputSel)}); i.focus(); i.select();})()`);
  const base = { key: 'Backspace', code: 'Backspace', windowsVirtualKeyCode: 8 };
  await page.send('Input.dispatchKeyEvent', Object.assign({ type: 'keyDown', commands: ['deleteBackward'] }, base));
  await page.send('Input.dispatchKeyEvent', Object.assign({ type: 'keyUp' }, base));
  await sleep(300);
  return page.eval(`document.querySelector(${JSON.stringify(inputSel)}).value`);
}

/** プルダウンを選ぶ（value の選択肢。無ければ例外） */
async function chooseValue(page, selectSel, value) {
  const tdSel = await mark(page, `var s=document.querySelector(${JSON.stringify(selectSel)}); return s? s.closest('td') : null;`, 'select-td');
  if (!tdSel) throw new Error('プルダウンが見つかりません: ' + selectSel);
  await page.click(tdSel);
  const r = await page.eval(`(function(){var s=document.querySelector(${JSON.stringify(selectSel)});
    var idx=-1; for (var i=0;i<s.options.length;i++){ if (s.options[i].value===${JSON.stringify(String(value))}) idx=i; }
    if (idx<0) return null;
    s.focus(); s.selectedIndex=idx;
    s.dispatchEvent(new Event('input',{bubbles:true})); s.dispatchEvent(new Event('change',{bubbles:true}));
    return s.options[idx].text; })()`);
  if (r === null) throw new Error(`プルダウンに値 ${value} がありません: ${selectSel}`);
  return r;
}

/** 表示中の取引先（子の一覧に出している取引先ID） */
async function currentParentId(page) {
  return page.eval(`(document.querySelector('input[name=selectedTorihikisakiId]')||{}).value||''`);
}

/**
 * 取引先の行を選ぶ（取引先コードのセルを押す）。登録済みの行なら子の一覧の読み込みを待つ。
 * 行替えの確認でエラーが出たら、そのメッセージ付きで例外にする。
 */
async function selectParent(page, trSel, { cell = 'col-tori-cd' } = {}) {
  const id = await page.eval(`(function(){var tr=document.querySelector(${JSON.stringify(trSel)}); var i=tr&&tr.querySelector('input[name$=".torihikisakiId"]'); return i? i.value : '';})()`);
  await clickCell(page, trSel, tdOf(cell), 'sel-parent');
  const end = Date.now() + 30000;
  while (Date.now() < end) {
    const d = await dialogState(page);
    if (d.error) throw new Error('取引先の行を替えられません: ' + d.errorMsg);
    if (id) {
      if (await currentParentId(page) === id) break;
    } else if (await page.eval(`!!document.querySelector('#child1Grid tbody tr .row-status')`)) break;
    await sleep(200);
  }
  await sleep(900);
  return id;
}

/** 子の一覧の行（新規行を含む。削除保留を除く）の数 */
async function childCounts(page) {
  return page.eval(`(function(){function c(g,reg){return Array.from(document.querySelectorAll(g+' tbody tr')).filter(function(r){var s=r.querySelector('.row-status');if(!s||r.style.display==='none'||s.value==='deleted')return false;return reg? s.value!=='added' : true;}).length;}
    return {mado:c('#child1Grid',true), hosyu:c('#child2Grid',true)}; })()`);
}

module.exports = {
  BASE, SCREEN_URL, login, openScreen, dialogState, waitDialog, waitAnyDialog, noDialogWithin, closeErrorDialog, mark,
  parentRowByIdJs, parentRowByNameJs, blankRowJs, childRowJs, clickCell, tdOf, typeInto, clearInput, chooseValue,
  currentParentId, selectParent, childCounts,
};
