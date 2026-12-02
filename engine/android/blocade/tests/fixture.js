var resolver;
var reqState;
var callback;
var output = [];
var requestCount = 0;
function fetch(url) {
  requestCount++;
  reqState = url.substring(url.lastIndexOf('/')+2);
  return {then: function(resolve) {resolver = resolve;}};
}
function setInterval(fn, delay, arg) {callback = function(){fn(arg)}; return 7;}
function clearInterval(id) { output.push('clear:'+id); }
function pool() {
  return [JSON.stringify, JSON.parse, encodeURIComponent, 'http://127.0.0.1:37461/',
    'status', 'state', 'active', 'pending', 'headers', 'get', 'display', 'turn', 'type', 'winner',
    Function.prototype.bind, setInterval, clearInterval, fetch];
}
globalThis.pool = pool;
function setup(seat) {
  let ref = {current:{status:'active',pending:null,display:{turn:0,players:[],walls:[]}}};
  let submit = function(action){ output.push('sent:'+action.type); };
  function effect(value) { return [seat,ref,submit,value]; }
  return {effect:effect, ref:ref};
}
var h = setup(0);
var cleanup = h.effect();
var first = resolver;
var firstState = reqState;
callback();
if (requestCount !== 1) output.push('duplicate');
h.ref.current.display.turn = 1;
first({headers:{get:function(name){if(name==='status')return '{"type":"move"}';if(name==='state')return firstState;}}});
callback();
if (requestCount !== 2) output.push('missing-ponder');
var opponent = resolver;
var opponentState = reqState;
opponent({headers:{get:function(name){if(name==='status')return '{"type":"move"}';if(name==='state')return opponentState;}}});
h.ref.current.display.turn = 0;
callback();
if (requestCount !== 3) output.push('missing');
var second = resolver;
var secondState = reqState;
second({headers:{get:function(name){if(name==='status')return '{"type":"move"}';if(name==='state')return secondState;}}});
h.ref.current.status = "finished";
h.ref.current.display.winner = 0;
callback();
if (requestCount !== 4) output.push("missing-result");
cleanup();
second({headers:{get:function(name){if(name==='status')return '{"type":"move"}';if(name==='state')return secondState;}}});
print(output.join('|'));
