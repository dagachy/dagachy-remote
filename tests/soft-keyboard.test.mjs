import assert from 'node:assert/strict';
import test from 'node:test';
import { installSoftKeyboard, isAndroidTouchDevice } from '../web/input-soft-keyboard.js';

const desktopTabletUA = 'Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/159.0.0.0 Safari/537.36';

function setNavigator(userAgent, maxTouchPoints) {
  Object.defineProperty(globalThis, 'navigator', { configurable: true, value: { userAgent, maxTouchPoints } });
}

function install() {
  setNavigator(desktopTabletUA, 5);
  globalThis.document = { activeElement: null, getElementById: () => null };
  const listeners = new Map();
  const field = {
    value: '',
    addEventListener: (type, fn) => listeners.set(type, fn),
    setSelectionRange() {},
    setAttribute() {},
    focus() {},
    blur() {},
  };
  let host = '';
  installSoftKeyboard({
    stage: { addEventListener() {}, contains: () => false },
    touchViewer: true,
    softKeyboard: field,
    latched: new Set(),
    modifiers: () => 0,
    send: (message) => { host += message.text; },
    keyTap: (code) => { if (code === 'Backspace') host = Array.from(host).slice(0, -1).join(''); },
  });
  const fire = (type, event = {}) => listeners.get(type)?.(event);
  const compose = (text) => {
    field.value = '\u200b' + text;
    fire('input', { isComposing: true });
  };
  return { field, fire, compose, host: () => host };
}

test('a tablet in desktop-site mode is treated as Android', () => {
  setNavigator(desktopTabletUA, 5);
  assert.equal(isAndroidTouchDevice(true), true);
  assert.equal(isAndroidTouchDevice(false), false);
  setNavigator(desktopTabletUA, 0);
  assert.equal(isAndroidTouchDevice(true), false);
});

test('composing text reaches the host as it is typed, and only once', async () => {
  const kb = install();
  kb.fire('compositionstart');
  for (const text of ['a', 'ab', 'abc']) {
    kb.compose(text);
    assert.equal(kb.host(), text);
  }
  // Order recorded on the tablet when "/" ends the word.
  kb.fire('compositionend');
  kb.field.value = '\u200babc/';
  kb.fire('input', { isComposing: false, inputType: 'insertText' });
  await new Promise((resolve) => setTimeout(resolve, 5));
  assert.equal(kb.host(), 'abc/');
});

test('Hangul syllables are rewritten in place', async () => {
  const kb = install();
  kb.fire('compositionstart');
  for (const text of ['ㅎ', '하', '한']) kb.compose(text);
  kb.fire('compositionend');
  kb.fire('compositionstart');
  for (const text of ['한ㄱ', '한그', '한글']) kb.compose(text);
  kb.fire('compositionend');
  await new Promise((resolve) => setTimeout(resolve, 5));
  assert.equal(kb.host(), '한글');
});

test('erasing a whole composition erases it on the host', () => {
  const kb = install();
  kb.fire('compositionstart');
  kb.compose('ab');
  kb.compose('');
  assert.equal(kb.host(), '');
});

test('a desktop viewer composes locally only for an Android host', () => {
  setNavigator('Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7)', 0);
  globalThis.document = { activeElement: null, getElementById: () => null };
  for (const [platform, proxied] of [['android', true], ['macos', false]]) {
    const listeners = new Map();
    const keys = [];
    let focused = false;
    let sent = '';
    const field = {
      value: '',
      addEventListener: (type, fn) => listeners.set(type, fn),
      setSelectionRange() {},
      setAttribute() {},
      focus() { focused = true; },
      blur() {},
    };
    const keyboard = installSoftKeyboard({
      stage: { addEventListener: (type, fn) => listeners.set('stage-' + type, fn), contains: () => false },
      touchViewer: false,
      softKeyboard: field,
      latched: new Set(),
      modifiers: () => 0,
      send: (message) => { sent += message.text; },
      keyTap() {},
      onHardwareKey: (event) => keys.push(event.key),
      getHost: () => ({ platform }),
    });
    listeners.get('stage-focus')();
    assert.equal(focused, proxied);
    assert.equal(keyboard.usesInputProxy(), proxied);
    for (const event of [{ key: 'Process', keyCode: 229 }, { key: 'HangulMode' }, { key: 'a', keyCode: 65 }])
      listeners.get('keydown')({ type: 'keydown', ...event });
    assert.deepEqual(keys, proxied ? ['a'] : []);
    if (proxied) {
      field.value = '\u200b한';
      listeners.get('input')({ isComposing: true });
      assert.equal(sent, '한');
    }
  }
});
