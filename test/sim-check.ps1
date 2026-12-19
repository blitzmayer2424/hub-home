# Headless run of the radio sim: builds build\sim.html, opens it in a hidden Chrome (its own
# temporary profile), runs Cold boot / Car woke up / Reload + the media-bar checks through the
# DevTools protocol, prints PASS/FAIL and closes only the Chrome it started. Nothing to install.
# Note: desktop Chrome is much newer than the radio's WebView 95, so this checks logic, not looks.
#   .\test\sim-check.ps1        (exit code 0 = all passed)
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot
& (Join-Path $PSScriptRoot 'radio-sim.ps1') | Out-Host
$sim = (Join-Path $root 'build\sim.html') -replace '\\', '/'
$chrome = @('C:\Program Files\Google\Chrome\Application\chrome.exe',
            'C:\Program Files (x86)\Microsoft\Edge\Application\msedge.exe') | ? { Test-Path $_ } | Select -First 1
if (-not $chrome) { throw 'Chrome/Edge not found' }
$port = 9333
$prof = Join-Path $env:TEMP ('hubsim-' + [guid]::NewGuid().ToString('N'))
$p = Start-Process $chrome -PassThru -ArgumentList @('--headless=new', "--remote-debugging-port=$port",
      "--user-data-dir=$prof", '--no-first-run', '--window-size=1060,820', "file:///$sim")

$checks = @'
(async () => {
  const sleep = ms => new Promise(r => setTimeout(r, ms)), R = {};
  for (let i = 0; i < 50 && !window.SIM; i++) await sleep(100);
  SIM.prefs.uiScale = '160'; SIM.prefs.mcScale = '160'; SIM.prefs.npScale = '160'; SIM.prefs.barCap = '0';
  SIM.coldBoot(); await sleep(2500); R.coldBoot = SIM.check();
  SIM.carWake();  await sleep(800);  R.carWake  = SIM.check();
  SIM.reload();   await sleep(2500); R.reload   = SIM.check();
  const W = SIM.frame(), d = W.document, ok = c => !!c;
  const icon = () => d.getElementById('npIcon').getAttribute('d').startsWith('M7') ? 'pause' : 'play';
  let phone = true, sent = [];
  W.A.nowPlaying = () => JSON.stringify({title:'T', artist:'A', playing:phone, art:''});
  W.A.media = c => sent.push(c);
  W.refreshNP();
  const m = {};
  m.startsPause   = icon() === 'pause';
  d.querySelector('.rb.play').click(); m.instantFlip = icon() === 'play'; m.sentPlay = sent[0] === 'play';
  phone = false; await sleep(2800); m.staysPaused = icon() === 'play';
  W.A.nowPlaying = () => JSON.stringify({title:'P', artist:'Q', playing:true, art:'', push:true});
  W.refreshNP(); m.pushMode = W.npPushOn === true;
  W.A.nowPlaying = () => JSON.stringify({title:'X', artist:'Y', playing:true, art:'k1', push:true});
  W.A.nowArt = () => 'data:image/gif;base64,R0lGODlhAQABAIAAAP///wAAACH5BAEAAAAALAAAAAABAAEAAAICRAEAOw==';
  if (W.npPush) W.npPush(); else W.refreshNP();
  await sleep(150);
  m.coverShown  = d.getElementById('npArt').style.display === '';
  m.titleShown  = d.getElementById('npTitle').textContent === 'X';
  W.A.nowPlaying = () => '{}'; W.refreshNP();
  m.noteBack    = d.getElementById('npArt').style.display === 'none';
  const nb = d.getElementById('nowbar'), bar = nb.getBoundingClientRect();
  const q = s => d.querySelector('#nowbar > ' + s).getBoundingClientRect();
  const w3 = [q('.np').width, q('.npbtns').width, q('.tog').width];
  m.barThirds   = Math.max.apply(null, w3) - Math.min.apply(null, w3) <= 2;
  m.barCentered = Math.abs((q('.npbtns').left + q('.npbtns').right) / 2 - (bar.left + bar.right) / 2) <= 3;
  d.querySelector('#barSeg button[data-b="br"]').click();
  m.barSwap     = q('.tog').left < q('.np').left && Math.abs((q('.npbtns').left + q('.npbtns').right) / 2 - (bar.left + bar.right) / 2) <= 3;
  d.querySelector('#barSeg button[data-b="np"]').click();
  m.barUnswap   = q('.np').left < q('.tog').left;
  // Layout tab. Prefs start music + now playing at 160% with the bar height limit off.
  const rs = () => [].slice.call(d.querySelectorAll('#nowbar .rb')).map(e => e.getBoundingClientRect());
  const art = () => d.querySelector('#nowbar .art').getBoundingClientRect();
  const sizeOk = () => { const b = rs(), mid = q('.npbtns'), w = [q('.np').width, q('.npbtns').width, q('.tog').width];
    return Math.max.apply(null, w) - Math.min.apply(null, w) <= 2 && b.every(r => r.left >= mid.left - 1 && r.right <= mid.right + 1)
      && b[0].right <= b[1].left && b[1].right <= b[2].left && art().right <= q('.np').right + 1 && art().left >= q('.np').left - 1; };
  const gapW = () => rs()[1].left - rs()[0].right;
  const brW = () => Math.round(d.querySelector('#nowbar .bright').getBoundingClientRect().width);
  const cssv = k => parseFloat(W.getComputedStyle(d.documentElement).getPropertyValue(k));
  const L = async o => { W.setLayout(o); await sleep(60); };
  const br0 = brW();
  m.size160Fits   = sizeOk() && Math.round(rs()[1].width) >= 69 && Math.round(art().width) >= 73;
  m.size160Spread = gapW() >= 25;
  await L({mc:80, np:80}); const g80 = gapW();
  m.size80Fits    = sizeOk() && Math.round(rs()[1].width) <= 36;
  await L({mc:90}); m.splay15 = gapW() / g80 >= 1.25;          // 12.5% bigger buttons x 15% more spread
  await L({br:160}); m.brightThicker = cssv('--brV') >= 1.59 && Math.abs(brW() - br0) <= 1;   // width never changes
  await L({br:100});
  m.brightFixed   = Math.abs(brW() - br0) <= 1;
  await L({capOn:true, cap:78, mc:160, np:160, br:160}); const nbH = d.getElementById('nowbar').getBoundingClientRect().height;
  m.capHolds      = nbH <= 79 && sizeOk() && rs()[1].height <= 55;
  m.capSpreads    = gapW() >= 30;                               // stopped growing, spread out instead
  await L({capOn:false, mc:100, np:100, br:100, masterOn:true, master:120, ui:80});
  m.masterAll     = [cssv('--ui'), cssv('--mcV'), cssv('--npA'), cssv('--brV')].every(v => Math.abs(v - 1.2) < .01) && sizeOk();
  await L({masterOn:false}); m.masterOffRestores = Math.abs(cssv('--ui') - .8) < .01 && Math.abs(cssv('--mcV') - 1) < .01;
  m.coverLeftEdge = art().left - q('.np').left <= 17;
  d.querySelector('#barSeg button[data-b="br"]').click(); await sleep(60);
  m.coverRightEdge = q('.np').right - art().right <= 17 && sizeOk();
  d.querySelector('#barSeg button[data-b="np"]').click();
  await L({clk:100}); const t1 = d.getElementById('time').getBoundingClientRect();
  await L({clk:150}); const t2 = d.getElementById('time').getBoundingClientRect();
  m.clockBigger   = t2.height >= t1.height * 1.4;
  m.clockNotDropped = t2.top <= t1.top + 1;
  await L({clk:100, ui:100, capOn:true});
  m.layoutTab     = !!d.querySelector('#tabSeg button[data-t="layout"]') && !!d.querySelector('.tab[data-tab="layout"] #mcStep')
                    && !d.querySelector('.tab[data-tab="theme"] #mcStep');
  // Settings tabs: Top (default) vs Left rail. Left = rail ~10-20% wide on the left, tabs stacked, page beside it, tap switches tab.
  d.getElementById('gear').click(); await sleep(150);
  const sb = d.getElementById('settings').getBoundingClientRect();
  W.setStabs('left', false); await sleep(80);
  const rail = d.querySelector('#settings .shead').getBoundingClientRect(), tb = [].slice.call(d.querySelectorAll('#tabSeg button')).map(e => e.getBoundingClientRect());
  d.querySelector('#tabSeg button[data-t="car"]').click(); await sleep(80);
  const page = d.querySelector('#settings .tab.on').getBoundingClientRect();
  m.tabsLeft = rail.left <= sb.left + 1 && rail.width >= sb.width * .1 && rail.width <= sb.width * .2
    && tb.every((r, i) => i === 0 || r.top >= tb[i - 1].bottom - 1) && page.left >= rail.right - 1
    && d.querySelector('#tabSeg button[data-t="car"]').classList.contains('sel') && d.querySelector('.tab[data-tab="car"]').classList.contains('on');
  W.setStabs('top', false); await sleep(80);
  const tb2 = [].slice.call(d.querySelectorAll('#tabSeg button')).map(e => e.getBoundingClientRect());
  m.tabsTop = tb2.every(r => Math.abs(r.top - tb2[0].top) <= 1);
  // Text size 150% (worst case) in both tab styles: text scales, clock digits don't, nothing clipped or overflowing.
  const fsz = sel => parseFloat(W.getComputedStyle(d.querySelector(sel)).fontSize);
  const clk0 = fsz('#time'), date0 = fsz('#date');
  await L({fs:150});
  m.textScales = Math.abs(fsz('#date') - date0 * 1.5) < .6 && Math.abs(fsz('#time') - clk0) < .1;
  const noClip = () => { const st = d.getElementById('settings'); if (st.scrollWidth > st.clientWidth + 1) return false;
    return [].slice.call(d.querySelectorAll('#settings .tab.on .seg, #settings .tab.on .step, #tabSeg')).every(e => e.scrollWidth <= e.clientWidth + 1 && e.scrollHeight <= e.clientHeight + 1); };
  let clipOk = true;
  for (const side of ['top', 'left']) { W.setStabs(side, false);
    for (const t of ['theme', 'layout', 'car', 'wall']) { d.querySelector('#tabSeg button[data-t="' + t + '"]').click(); await sleep(60); if (!noClip()) { clipOk = false; m['clip_' + side + '_' + t] = false; } } }
  m.text150NoClip = clipOk;
  // Dev > Performance: long lines wrap inside the page in both tab styles (they ran off the right edge in Left mode).
  let perfOk = true;
  for (const side of ['top', 'left']) { W.setStabs(side, false); d.querySelector('#tabSeg button[data-t="dev"]').click(); await sleep(60);
    const pu = d.getElementById('perfU'), old = pu.textContent;
    pu.textContent = 'Last update: 8.54s total = install+compile 4.85s · reopen signal 0.27s · app start 3.43s (inside: copy 0.37s · read+compile 1.20s · ui 0.40s) · ' + 'x'.repeat(90);
    const st = d.getElementById('settings').getBoundingClientRect(), r = pu.getBoundingClientRect();
    if (r.right > st.right + 1 || pu.scrollWidth > pu.clientWidth + 1) { perfOk = false; m['perfClip_' + side] = false; }
    pu.textContent = old; }
  m.perfNoClip = perfOk;
  W.setStabs('top', false); d.getElementById('sclose').click(); await sleep(60);
  m.text150Bar = sizeOk();
  await L({fs:100});
  d.getElementById('sclose').click(); await sleep(100);
  // DJ cat: 12 frames/s riding the rain's frames when Matrix runs, on his own timer otherwise; leaving Matrix frees the canvases.
  const catOn0 = W.DJCAT.isOn(), bg0 = W.bgMode;
  if (!catOn0) W.DJCAT.set(true); await sleep(150);
  const cc = d.getElementById('djcat').getContext('2d'), oc = cc.clearRect; let n = 0;
  cc.clearRect = function () { n++; return oc.apply(this, arguments); };
  const catRate = async () => { n = 0; await sleep(2000); return n / 2; };
  W.setBg('matrix', false); await sleep(300); const rRain = await catRate();
  m.catRidesRain = W.MX.isRunning() && rRain >= 10 && rRain <= 14;
  W.setBg('solid', false); await sleep(300); const rOwn = await catRate();
  m.catOwnTimer = !W.MX.isRunning() && rOwn >= 10 && rOwn <= 14;
  m.rainFreed = d.getElementById('mxF').width === 0 && d.getElementById('mxB').width === 0;
  W.setBg('matrix', false); await sleep(300);
  m.rainRestarts = W.MX.isRunning() && d.getElementById('mxF').width > 0;
  delete cc.clearRect;
  W.setBg(bg0, false); if (!catOn0) W.DJCAT.set(false);
  m['catFps_rain' + rRain + '_own' + rOwn] = true;   // info line
  // Native rain switch (Dev): the page hands the rain to Hub's GPU surface, hides its own canvases, goes see-through,
  // and frees the surface when leaving Matrix; with the switch off everything is the normal canvas rain.
  const bgP = SIM.prefs.bg, nrP = SIM.prefs.rainNative;
  SIM.prefs.rainNative = '1'; SIM.prefs.bg = 'matrix'; const ln0 = SIM.lines.length; SIM.reload(); await sleep(2500);
  { const W2 = SIM.frame(), d2 = W2.document, h = d2.documentElement, LG = () => SIM.lines.slice(ln0).join('\n');
    m.nrainRoutes = h.classList.contains('nrain') && h.classList.contains('nrainOn') && /rainShow true/.test(LG()) && /rainStart/.test(LG()) && !W2.MX.isRunning();
    m.nrainCanvasOff = W2.getComputedStyle(d2.getElementById('mxF')).display === 'none' && W2.getComputedStyle(d2.getElementById('mxB')).display === 'none';
    m.nrainSeeThrough = W2.getComputedStyle(d2.body).backgroundColor === 'rgba(0, 0, 0, 0)';
    m.nrainSwitchShown = d2.getElementById('nrainRow').style.display !== 'none' && d2.getElementById('nrainTgl').classList.contains('on');
    m.nrainNoErrors = SIM.errors.length === 0;
    W2.setBg('solid', false); await sleep(100);
    m.nrainFreed = /rainShow false/.test(LG()) && !h.classList.contains('nrainOn'); }
  SIM.prefs.rainNative = nrP || ''; SIM.prefs.bg = bgP; SIM.reload(); await sleep(2500);
  { const d3 = SIM.frame().document; m.nrainOffIsNormal = !d3.documentElement.classList.contains('nrain') && !d3.getElementById('nrainTgl').classList.contains('on'); }
  // The real Dev switch and "Restart page" restart through Hub's loader (reloadUi), never location.reload(),
  // and the page comes back up each time (switch on -> native, switch off -> canvas).
  const up = () => SIM.readyAt > 0 && SIM.errors.length === 0;
  let ln1 = SIM.lines.length; SIM.frame().document.getElementById('nrainTgl').click(); await sleep(2500);
  m.nrainSwitchOnReloads = /reloadUi/.test(SIM.lines.slice(ln1).join('\n')) && up() && SIM.frame().document.documentElement.classList.contains('nrain') && SIM.prefs.rainNative === '1';
  ln1 = SIM.lines.length; SIM.frame().document.getElementById('nrainTgl').click(); await sleep(2500);
  { const L1 = SIM.lines.slice(ln1).join('\n'); m.nrainSwitchOffReloads = /rainShow false/.test(L1) && /reloadUi/.test(L1) && up() && !SIM.frame().document.documentElement.classList.contains('nrain') && SIM.prefs.rainNative === '0'; }
  ln1 = SIM.lines.length; SIM.frame().document.getElementById('simCold').click(); await sleep(2500);
  m.restartPageReloads = /reloadUi/.test(SIM.lines.slice(ln1).join('\n')) && up();
  SIM.prefs.rainNative = nrP || '';
  // Car tab "AA goodbye at ignition off": OFF when the pref was never set, click stores '1' then '0',
  // and the row is offered because the stub has HUR installed.
  { const abP = SIM.prefs.aaBye; delete SIM.prefs.aaBye; SIM.reload(); await sleep(2500);
    const W4 = SIM.frame(), d4 = W4.document, t4 = d4.getElementById('aaByeTgl');
    m.aaByeDefaultOff = !!t4 && !t4.classList.contains('on') && !('aaBye' in SIM.prefs);
    t4.click(); m.aaByeOnStores1 = t4.classList.contains('on') && SIM.prefs.aaBye === '1';
    t4.click(); m.aaByeOffStores0 = !t4.classList.contains('on') && SIM.prefs.aaBye === '0';
    if (W4.CAR && W4.CAR.open) W4.CAR.open();
    m.aaByeRowShownWithHur = d4.getElementById('aaByeRow').style.display !== 'none';
    m.aaByeOtherCarDefaultsOn = d4.getElementById('volTgl').classList.contains('on') || SIM.prefs.carVol === '0';
    m.aaByeNoErrors = SIM.errors.length === 0;
    if (abP === undefined) delete SIM.prefs.aaBye; else SIM.prefs.aaBye = abP; }
  R.media = m;
  return JSON.stringify(R);
})()
'@

$fail = $false
try {
    $tab = $null
    for ($i = 0; $i -lt 40 -and -not $tab; $i++) {
        Start-Sleep -Milliseconds 250
        try { $tab = (Invoke-RestMethod "http://127.0.0.1:$port/json") | ? { $_.type -eq 'page' } | Select -First 1 } catch {}
    }
    if (-not $tab) { throw 'Headless Chrome did not start' }
    $ws = New-Object Net.WebSockets.ClientWebSocket
    $ws.ConnectAsync([Uri]$tab.webSocketDebuggerUrl, [Threading.CancellationToken]::None).Wait()
    $msg = @{ id = 1; method = 'Runtime.evaluate'; params = @{ expression = $checks; awaitPromise = $true; returnByValue = $true } } | ConvertTo-Json -Depth 5 -Compress
    $b = [Text.Encoding]::UTF8.GetBytes($msg)
    $ws.SendAsync([ArraySegment[byte]]$b, 'Text', $true, [Threading.CancellationToken]::None).Wait()
    $sb = New-Object Text.StringBuilder; $buf = New-Object byte[] 65536
    do {
        $r = $ws.ReceiveAsync([ArraySegment[byte]]$buf, [Threading.CancellationToken]::None); $r.Wait()
        [void]$sb.Append([Text.Encoding]::UTF8.GetString($buf, 0, $r.Result.Count))
        if ($r.Result.EndOfMessage) {
            $o = $sb.ToString() | ConvertFrom-Json
            if ($o.id -eq 1) { break }; [void]$sb.Clear()
        }
    } while ($true)
    if ($o.result.exceptionDetails) { throw ('Page error: ' + $o.result.exceptionDetails.exception.description) }
    $res = $o.result.result.value | ConvertFrom-Json
    foreach ($k in 'coldBoot', 'carWake', 'reload') {
        $c = $res.$k; $pass = $c.ok -and $c.tiles -gt 0 -and $c.updates -and (@($c.errors).Count -eq 0)
        if (-not $pass) { $fail = $true }
        '{0,-9} {1}  tiles={2} updates={3} errors={4}' -f $k, ($(if ($pass) { 'PASS' } else { 'FAIL' })), $c.tiles, $c.updates, (@($c.errors) -join '; ')
    }
    foreach ($pr in $res.media.PSObject.Properties) {
        if (-not $pr.Value) { $fail = $true }
        'media     {0}  {1}' -f ($(if ($pr.Value) { 'PASS' } else { 'FAIL' })), $pr.Name
    }
} finally {
    if ($ws) { $ws.Dispose() }
    # only the Chrome processes this script started (they all carry our temp profile path)
    Get-CimInstance Win32_Process -Filter "Name='chrome.exe' OR Name='msedge.exe'" |
        ? { $_.CommandLine -and $_.CommandLine.Contains($prof) } |
        % { Stop-Process -Id $_.ProcessId -Force -ErrorAction SilentlyContinue }
    Stop-Process -Id $p.Id -Force -ErrorAction SilentlyContinue
    Start-Sleep -Milliseconds 500
    Remove-Item $prof -Recurse -Force -ErrorAction SilentlyContinue
}
# Hub Keyboard logic (laptop-only Java tests)
& (Join-Path $PSScriptRoot 'kbd-check.ps1')
if ($LASTEXITCODE -ne 0) { $fail = $true }
# AA goodbye decisions (laptop-only Java tests)
& (Join-Path $PSScriptRoot 'aa-check.ps1')
if ($LASTEXITCODE -ne 0) { $fail = $true }
# ATOTO LogicService recovery decisions (laptop-only Java tests)
& (Join-Path $PSScriptRoot 'logic-check.ps1')
if ($LASTEXITCODE -ne 0) { $fail = $true }
if ($fail) { 'RESULT: FAIL'; exit 1 } else { 'RESULT: ALL PASS'; exit 0 }
