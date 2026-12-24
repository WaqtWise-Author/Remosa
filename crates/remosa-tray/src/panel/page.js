// Keeps the page honest: counts down the code, and shows when a phone has paired or the code ran out.
(function () {
  'use strict';
  var state = document.getElementById('state');
  var startPaired = Number(state.dataset.paired);
  var seconds = Number(state.dataset.seconds);
  var countdown = document.getElementById('countdown');
  var card = document.getElementById('code');
  var done = document.getElementById('done');
  var expired = document.getElementById('expired');
  var steps = document.getElementById('steps');
  var statusLine = document.getElementById('status');
  var finished = false;

  var updateBox = document.getElementById('update');
  var updateTitle = document.getElementById('update-title');
  var updateText = document.getElementById('update-text');
  var updateProgress = document.getElementById('update-progress');
  var updateButton = document.getElementById('update-button');
  var updateLink = document.getElementById('update-link');
  var updateLine = document.getElementById('update-line');
  var checkButton = document.getElementById('check-updates');
  var autoButton = document.getElementById('auto-updates');
  var autoIsOn = true;

  function post(path) {
    return fetch(path, { method: 'POST' }).catch(function () { /* the program has quit */ });
  }

  updateButton.addEventListener('click', function () { updateButton.disabled = true; post('install-update'); });
  checkButton.addEventListener('click', function () { checkButton.disabled = true; post('check-updates'); });
  autoButton.addEventListener('click', function () { post('auto-updates?on=' + (autoIsOn ? '0' : '1')); });

  var signInText = document.getElementById('sign-in-text');
  var signInButton = document.getElementById('sign-in-button');
  var signInOff = document.getElementById('sign-in-off');
  // What was asked for, until the program says that it is being done.
  var signInAsked = false;

  function askSignIn(on) {
    signInAsked = true;
    signInButton.disabled = signInOff.disabled = true;
    post('sign-in?on=' + on).then(function () { signInAsked = false; });
  }
  signInButton.addEventListener('click', function () { askSignIn('1'); });
  signInOff.addEventListener('click', function () { askSignIn('0'); });

  function showSignIn(s) {
    var text = '';
    var button = null;
    switch (s.state) {
      case 'on':
        text = 'Paired phones can type your PIN or password, also right after this PC starts.';
        break;
      case 'outdated':
        text = 'On, with an older version than this Remosa.';
        button = 'Update it';
        break;
      case 'problem':
        text = 'It is installed but does not work.';
        button = 'Repair';
        break;
      case 'busy':
        text = 'Windows is asking for an administrator\u2019s permission\u2026';
        break;
      case 'off':
        text = 'Windows does not let Remosa type where the PIN or password goes until an administrator allows it, once.';
        button = 'Turn on';
        break;
      default:
        text = 'Looking\u2026';
    }
    signInText.textContent = s.message ? text + ' ' + s.message : text;
    signInButton.hidden = button === null;
    if (button !== null) signInButton.textContent = button;
    signInOff.hidden = !(s.state === 'on' || s.state === 'outdated' || s.state === 'problem');
    signInButton.disabled = signInOff.disabled = signInAsked;
  }

  var wakingText = document.getElementById('waking-text');
  var wakingButton = document.getElementById('waking-button');
  wakingButton.addEventListener('click', function () { wakingButton.disabled = true; post('only-wake-button'); });

  function showWaking(w) {
    var text = 'Over the network, only the Wake button on your phone wakes it.';
    if (w.state === 'busy') text = 'Windows is asking for an administrator\u2019s permission\u2026';
    if (w.state === 'others') {
      text = 'Other devices on your network can wake it too. Changing that stops the network for a few seconds.';
    }
    wakingText.textContent = w.message ? text + ' ' + w.message : text;
    wakingButton.hidden = w.state !== 'others';
    wakingButton.disabled = false;
  }

  // Only the address of a release on GitHub is ever put in a link.
  function projectAddress(url) {
    return typeof url === 'string' && /^https:\/\/github\.com\/[\w.-]+\/[\w.-]+\/releases\//.test(url);
  }

  function showUpdate(u) {
    autoIsOn = u.auto;
    var version = u.version;
    var box = true;
    var title = '';
    var text = '';
    var button = null;
    var progress = null;
    var linkText = 'What changed';
    var line = 'Remosa ' + u.current;
    var busy = false;

    switch (u.phase) {
      case 'available':
        title = 'Remosa ' + version + ' is available';
        text = u.can_install
          ? 'You have ' + u.current + '. Installing takes a moment, and Remosa restarts by itself.'
          : (u.by_hand || ('You have ' + u.current + '.'));
        if (u.can_install) button = 'Install and restart';
        else linkText = 'Open the release page';
        line += ' \u00b7 ' + version + ' is available';
        break;
      case 'downloading':
        title = 'Downloading Remosa ' + version + '\u2026';
        text = 'It is checked against the release\u2019s published checksum before anything is installed.';
        progress = u.percent === null ? -1 : u.percent;
        line = 'Downloading ' + version + '\u2026';
        busy = true;
        break;
      case 'installing':
        title = 'Installing Remosa ' + version + '\u2026';
        text = 'Windows may ask you to allow it.';
        line = 'Installing ' + version + '\u2026';
        busy = true;
        break;
      case 'restarting':
        title = 'Remosa ' + version + ' is installed';
        text = 'Remosa is restarting, and this page stops working. Open Remosa from the tray if you need it.';
        line = 'Restarting\u2026';
        busy = true;
        break;
      case 'install_failed':
        title = 'The update did not install';
        text = u.message || '';
        if (u.can_install) button = 'Try again';
        linkText = 'Open the release page';
        line += ' \u00b7 ' + version + ' is available';
        break;
      case 'checking':
        box = false;
        line = 'Checking for updates\u2026';
        busy = true;
        break;
      case 'up_to_date':
        box = false;
        line = 'Remosa ' + u.current + ' is up to date.';
        break;
      case 'check_failed':
        box = false;
        line = 'Could not check for updates: ' + (u.message || 'no answer');
        break;
      default:
        box = false;
    }

    updateBox.hidden = !box;
    updateTitle.textContent = title;
    updateText.textContent = text;
    updateButton.hidden = button === null;
    updateButton.disabled = false;
    if (button !== null) updateButton.textContent = button;
    updateProgress.hidden = progress === null;
    if (progress !== null) {
      if (progress < 0) updateProgress.removeAttribute('value');
      else updateProgress.value = progress;
    }
    updateLink.hidden = !(box && projectAddress(u.page));
    if (!updateLink.hidden) {
      updateLink.href = u.page;
      updateLink.textContent = linkText;
    }
    updateLine.textContent = line;
    checkButton.disabled = busy;
    autoButton.setAttribute('aria-checked', u.auto ? 'true' : 'false');
  }

  function clock(total) {
    var m = Math.floor(total / 60);
    var s = total % 60;
    return m + ':' + (s < 10 ? '0' : '') + s;
  }

  function show() {
    countdown.textContent = clock(Math.max(seconds, 0));
    if (seconds <= 0 && !finished) {
      card.hidden = true;
      steps.hidden = true;
      expired.hidden = false;
    }
  }

  setInterval(function () {
    if (seconds > 0) seconds -= 1;
    show();
  }, 1000);

  function poll() {
    fetch('status.json', { cache: 'no-store' })
      .then(function (response) { return response.json(); })
      .then(function (s) {
        statusLine.textContent = s.connected > 0
          ? s.connected + (s.connected === 1 ? ' phone is connected.' : ' phones are connected.')
          : (s.paired > 0 ? s.paired + (s.paired === 1 ? ' phone is paired.' : ' phones are paired.') : 'No phone is paired yet.');
        if (s.update) showUpdate(s.update);
        if (s.sign_in) showSignIn(s.sign_in);
        if (s.waking) showWaking(s.waking);
        if (s.paired > startPaired && !finished) {
          finished = true;
          card.hidden = true;
          steps.hidden = true;
          expired.hidden = true;
          done.hidden = false;
        }
      })
      .catch(function () { /* the program has quit: nothing more to show */ });
  }

  show();
  poll();
  setInterval(poll, 1500);
})();
