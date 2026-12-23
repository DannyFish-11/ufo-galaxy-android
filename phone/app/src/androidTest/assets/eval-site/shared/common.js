// 评测模拟网站共用:把用户提交的内容记进本站网页存储,log.html 列出来给评测核对。
(function () {
  var KEY = 'mika-eval-log';
  window.EvalLog = {
    // fields: [[名字, 值], …],记成一行「[kind] 名字=值; 名字=值」
    add: function (kind, fields) {
      var list = EvalLog.all();
      list.push('[' + kind + '] ' + fields.map(function (f) { return f[0] + '=' + String(f[1]).trim(); }).join('; '));
      localStorage.setItem(KEY, JSON.stringify(list));
    },
    all: function () {
      try { return JSON.parse(localStorage.getItem(KEY) || '[]'); } catch (e) { return []; }
    }
  };
  window.toast = function (text) {
    var t = document.createElement('div');
    t.textContent = text;
    t.style.cssText = 'position:fixed;left:50%;top:40%;transform:translateX(-50%);background:rgba(0,0,0,.78);color:#fff;padding:10px 18px;border-radius:8px;z-index:9999;font-size:14px';
    document.body.appendChild(t);
    setTimeout(function () { t.remove(); }, 1800);
  };
})();
