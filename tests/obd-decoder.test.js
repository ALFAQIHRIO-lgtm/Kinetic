'use strict';
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

for (const file of ['app/src/main/assets/kinetic/index.html', 'index.html']) {
  const html = fs.readFileSync(path.join(__dirname, '..', file), 'utf8');
  const take = name => {
    const match = html.match(new RegExp(`^  function ${name}\\([\\s\\S]*?^  }\\r?$`, 'm'))
      || html.match(new RegExp(`^  function ${name}\\(.*}\\r?$`, 'm'));
    assert.ok(match, `${file}: missing ${name}`);
    return match[0];
  };
  const source = ['parseHex', 'decodeDtc', 'dtcMessages', 'decodeDtcResponse'].map(take).join('\n');
  const decode = new Function(`${source}\nreturn decodeDtcResponse;`)();
  const check = (raw, codes) => assert.deepEqual(decode(raw, 3).codes, codes, `${file}: ${JSON.stringify(raw)}`);
  check('43010133', ['P0133']);
  check('43013300000000', ['P0133']);
  check('00A\r0:430401330300\r1:04200171000000', ['P0133', 'P0300', 'P0420', 'P0171']);
  check('43010133\r43010700', ['P0133', 'P0700']);
  check('4300', []);
  check('NO DATA', []);
  console.log(`ok ${file}`);
}
