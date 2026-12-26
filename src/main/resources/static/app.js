const $ = id => document.getElementById(id);
const API = '/api/matches/demo';
let token = localStorage.getItem('token');
let lastSeq = 0, current = null, retry = 1000, overKey = '', timer;
const seenChat = new Set();

function el(tag, text, cls = '') {
  const node = document.createElement(tag);
  node.textContent = text;          // textContent blocks script injection
  node.className = cls;
  return node;
}

function notice(text) {
  clearTimeout(timer);
  $('notice').textContent = text;
  timer = setTimeout(() => $('notice').textContent = '', 4000);
}

function nextTarget(b) {
  if (b.over >= 20 || b.wickets >= 10) {
    return { innings: b.innings === 1 ? 2 : 1, over: 1 };
  }
  return { innings: b.innings, over: b.over + 1 };
}

async function api(url, body) {
  const headers = { 'Content-Type': 'application/json' };
  if (token) headers.Authorization = 'Bearer ' + token;
  const res = await fetch(url, body ? { method: 'POST', headers, body: JSON.stringify(body) } : { headers });
  const data = await res.json().catch(() => ({}));
  if (res.status === 401 && token) signOut();
  if (!res.ok) throw new Error(data.error || 'Something went wrong (' + res.status + ')');
  return data;
}

function addBall(b) {
  if (b.seq <= lastSeq) return;     // ignore duplicates
  lastSeq = b.seq;
  current = b;
  const target = nextTarget(b);
  $('total').textContent = `${b.totalRuns}/${b.wickets}`;
  $('meta').textContent = `Innings ${b.innings} · ${b.overs} overs · Run rate ${Number(b.runRate).toFixed(2)}`;
  $('players').textContent = `${b.batter} facing ${b.bowler}`;
  $('predictTitle').textContent = `Predict innings ${target.innings}, over ${target.over}`;

  const mark = b.wicket ? 'W' : b.extra ? b.runs + (b.extra === 'wide' ? 'wd' : 'nb') : String(b.runs);
  const cls = 'chip ' + (b.wicket ? 'out' : b.runs === 4 ? 'four' : b.runs === 6 ? 'six' : '');
  const key = `${b.matchNo}-${b.innings}-${b.over}`;
  if (key !== overKey) { overKey = key; $('over').replaceChildren(); }
  $('over').append(el('span', mark, cls));

  const li = el('li', '');
  li.append(el('small', `${b.over - 1}.${b.ball}`), el('span', mark, cls),
            el('span', b.commentary || `${b.bowler} to ${b.batter}`));
  $('balls').querySelector('.empty')?.remove();
  $('balls').prepend(li);
  while ($('balls').children.length > 30) $('balls').lastChild.remove();
}

function addChat(m) {
  if (seenChat.has(m.id)) return;
  seenChat.add(m.id);
  $('chat').querySelector('.empty')?.remove();
  const li = el('li', '');
  li.append(el('strong', m.name + ': '), el('span', m.text));
  $('chat').append(li);
  $('chat').scrollTop = $('chat').scrollHeight;
}

// On reconnect we send the last seq, so the server replays only missed balls
function connect() {
  const scheme = location.protocol === 'https:' ? 'wss' : 'ws';
  const ws = new WebSocket(`${scheme}://${location.host}/ws?matchId=demo&since=${lastSeq}`);
  ws.onopen = () => {
    $('status').textContent = '● Live';
    $('status').style.color = 'var(--accent)';
    retry = 1000;
    api(API + '/chat').then(d => d.messages.forEach(addChat)).catch(e => notice(e.message));
  };
  ws.onmessage = e => {
    const m = JSON.parse(e.data);
    m.type === 'chat' ? addChat(m) : addBall(m);
  };
  ws.onclose = () => {
    $('status').textContent = 'Reconnecting…';
    $('status').style.color = '';
    setTimeout(connect, retry);
    retry = Math.min(retry * 2, 10000);
  };
}

async function loadBoard() {
  try {
    const rows = (await api(API + '/leaderboard')).leaderboard;
    $('board').replaceChildren(...(rows.length
      ? rows.map((r, i) => el('li', `${i + 1}. ${r.name}: ${r.points} pts`))
      : [el('li', 'No scores yet. Be the first to predict.', 'empty')]));
  } catch (e) {
    $('board').replaceChildren(el('li', 'Could not load the leaderboard', 'empty'));
  }
}

const showUser = () => $('account').textContent = token ? 'Log out' : 'Sign in';

function signOut() {
  token = null;
  localStorage.removeItem('token');
  showUser();
}

function needLogin() {
  if (token) return false;
  $('auth').showModal();
  return true;
}

document.querySelector('nav').onclick = e => {
  if (!e.target.dataset.tab) return;
  document.querySelectorAll('nav button').forEach(btn => {
    btn.setAttribute('aria-pressed', btn === e.target);
    $(btn.dataset.tab).hidden = btn !== e.target;
  });
};

$('account').onclick = () => token ? signOut() : $('auth').showModal();
$('close').onclick = () => $('auth').close();

$('authForm').onsubmit = async e => {
  e.preventDefault();
  $('authError').textContent = '';
  try {
    const data = await api('/api/auth/' + e.submitter.value,
      { email: $('email').value, password: $('password').value, name: $('name').value });
    token = data.token;
    localStorage.setItem('token', token);
    showUser();
    $('auth').close();
    notice('Welcome, ' + data.user.name);
  } catch (err) { $('authError').textContent = err.message; }
};

$('buckets').onclick = async e => {
  const bucket = e.target.dataset.b;
  if (!bucket || needLogin()) return;
  if (!current) return notice('Wait for the first ball');
  const { innings, over } = nextTarget(current);
  try {
    await api(API + '/predictions', { innings, over, bucket });
    notice(`Saved: ${bucket} runs in innings ${innings}, over ${over}`);
  } catch (err) { notice(err.message); }
};

$('chatForm').onsubmit = async e => {
  e.preventDefault();
  if (needLogin()) return;
  try {
    addChat(await api(API + '/chat', { text: $('text').value }));
    $('text').value = '';
  } catch (err) { notice(err.message); }
};

$('askForm').onsubmit = async e => {
  e.preventDefault();
  if (needLogin()) return;
  $('answer').textContent = 'Thinking…';
  try {
    $('answer').textContent = (await api(API + '/ask', { question: $('question').value })).answer;
  } catch (err) { $('answer').textContent = err.message; }
};

showUser();
connect();
loadBoard();
setInterval(loadBoard, 15000);

// PWA: install the service worker and show the last known scorecard even when offline
if ('serviceWorker' in navigator) navigator.serviceWorker.register('/sw.js');
fetch(API + '/balls?since=0').then(r => r.json()).then(d => d.balls.forEach(addBall)).catch(() => {});

// Voice: speak a question to "Ask the match"
const Rec = window.SpeechRecognition || window.webkitSpeechRecognition;
const IOS_BROWSER = /CriOS|FxiOS|EdgiOS/.test(navigator.userAgent);  // third-party browsers on iOS cannot use speech recognition
if (!Rec || IOS_BROWSER) {
  $('mic').hidden = true;
  $('question').placeholder = 'Who is the top scorer? (tip: use your keyboard mic to dictate)';
} else {
  let active = null;
  $('mic').onclick = () => {
    if (active) { active.stop(); return; }
    const r = new Rec();
    active = r;
    r.lang = 'en-IN';
    r.onstart = () => { $('mic').textContent = '⏹'; $('mic').setAttribute('aria-label', 'Stop listening'); };
    r.onresult = e => {
      $('question').value = e.results[0][0].transcript;
      $('question').focus();
      notice('Check the text, then press Ask.');
    };
    r.onerror = e => {
      if (e.error === 'aborted') return;
      const msg = {
        'no-speech': 'No speech heard. Try again.',
        'not-allowed': 'Microphone permission blocked.',
        'service-not-allowed': 'Voice input is not supported in this browser.',
        'language-not-supported': 'Voice language en-IN is unavailable here.'
      }[e.error] || `Voice error: ${e.error}.`;
      notice(msg);
    };
    r.onend = () => { active = null; $('mic').textContent = '🎤'; $('mic').setAttribute('aria-label', 'Speak your question'); };
    try { r.start(); } catch { active = null; notice('Could not start microphone.'); }
  };
}
