/* Fake ATOTO radio for testing Hub Home in a browser: stands in for MainActivity.Bridge (window.Android).
   Injected into the page by radio-sim.ps1, before the page's own script. State lives in the harness (parent.SIM)
   so it survives page reloads, like the radio's saved prefs do. Keep it in step with the bridge:
   radio-sim.ps1 warns about any bridge method missing here. */
(function(){
  var H=parent.SIM, st=H.state, prefs=H.prefs;
  function log(m){ H.log(m); }
  function nop(){}
  window.addEventListener('error',function(e){ H.pageError((e.message||'error')+' (line '+e.lineno+')'); });
  var APPS=[
    {label:'Open Headunit',pkg:'com.andrerinas.headunitrevived'},
    {label:'File Manager',pkg:'com.mediatek.filemanager'},
    {label:'Downloads',pkg:'com.android.providers.downloads.ui'},
    {label:'primitive ftpd',pkg:'org.primftpd'},
    {label:'BT Music',pkg:'com.zhonghong.zhbt/com.zhonghong.zhbt.MusicActivity'},
    {label:'Bluetooth',pkg:'com.zhonghong.zhbt'},
    {label:'Settings',pkg:'com.android.settings'},
    {label:'Spotify',pkg:'com.spotify.music'}];
  window.Android={
    listAllApps:function(){ return JSON.stringify(APPS); },
    listAllAppsFast:function(){ return JSON.stringify(APPS); },
    getBrightness:function(){ return st.bright; },
    setBrightness:function(v){ st.bright=v; },
    carApply:function(nightOn){ log('carApply('+nightOn+')'); },
    wakeTime:function(){ return String(st.wakeT); },
    volMax:function(){ return 39; },
    wifiOn:function(){ return st.wifi!==false; },
    openWifi:function(){ log('openWifi'); },
    listExtras:function(){ var e=st.extras||(st.extras={'com.adups.fota':true,'com.adups.fota.sysoper':true,'com.google.android.partnersetup':true}); return JSON.stringify(Object.keys(e).map(function(k){ return {pkg:k,label:k.split('.').pop(),on:e[k]}; })); },
    setExtra:function(p,on){ log('setExtra '+p+' '+on); if(st.extras&&p in st.extras){ st.extras[p]=on; return on; } return !on; },
    simWake:function(){ H.nativeWake(); },
    sysInfo:function(){ return JSON.stringify({up:Date.now()-st.bootT,temp:57}); },
    memInfo:function(){ return JSON.stringify({avail:450,total:1000,low:false}); },
    appInfo:function(id){ log('appInfo '+id); },
    launch:function(p){ log('launch '+p); },
    pickWallpaper:function(){ log('pickWallpaper'); },
    getWallpaper:function(){ return ''; },
    clearWallpaper:nop,
    media:function(c){ log('media '+c); },
    nowPlaying:function(){ return JSON.stringify({title:'',artist:'',playing:false,art:''}); },
    nowArt:function(){ return ''; },   // real one: small JPEG data: URL of the album cover, '' if none
    getPref:function(k){ return Object.prototype.hasOwnProperty.call(prefs,k)?prefs[k]:''; },
    setPref:function(k,v){ prefs[k]=''+v; },
    appVersion:function(){ return H.version; },
    getTestSource:function(){ return ''; },
    setTestSource:function(){ return ''; },
    uiOk:function(){ H.ready('uiOk'); },
    uiReady:function(js){ H.ready(js); },
    perfInfo:function(){ return JSON.stringify({launch:{ready:1500,web:400,page:300,fast:40,js:{pre:20,apps:40,post:30}}}); },
    uiStatus:function(){ return ''; },
    toggleTestSource:function(){ return false; },
    checkUpdate:function(){ log('checkUpdate'); setTimeout(function(){ if(window.onUpd) window.onUpd({state:'none',msg:'Up to date (simulated)'}); },300); },
    installUpdate:function(){ log('installUpdate'); },
    /* Old reflection bridge: on the real radio Mcu.status() finds no framework proxies -> {"source":false}.
       NOTE (2026-12-14): the page still SHOWS the Media/Radio/AUX buttons, because index.html has no
       .src.hide rule, and setSource does nothing on the real radio. Known bug, not fixed yet. */
    mcuStatus:function(){ return '{"source":false}'; },
    setSource:nop,
    /* Planned FM bridge (Java side not written yet). Formats are the radio's own (backup teardown 2026-12-14):
       freq in 10 kHz units (9990 = 99.9 FM; AM in kHz), region USA2. The tuner itself lives in parent.SIM.fm. */
    fmInfo:function(){ return JSON.stringify(H.fm.info()); },
    fmTune:function(f){ log('fmTune '+f); return H.fm.tune(+f); },
    fmStep:function(d){ log('fmStep '+d); return H.fm.step(d>0?1:-1); },
    fmSeek:function(d){ log('fmSeek '+d); return H.fm.seek(d>0?1:-1); },
    fmScan:function(){ log('fmScan'); return H.fm.scan(); },
    fmBand:function(b){ log('fmBand '+b); return H.fm.band(b); }
  };
})();
