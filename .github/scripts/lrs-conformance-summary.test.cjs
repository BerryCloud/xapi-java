// Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
'use strict';

const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { spawnSync } = require('node:child_process');
const { test } = require('node:test');
const { summarise } = require('./lrs-conformance-summary.cjs');

function fixture(t, overrides = {}) {
  const directory = fs.mkdtempSync(path.join(os.tmpdir(), 'lrs-conformance-'));
  t.after(() => fs.rmSync(directory, { recursive: true, force: true }));
  const report = {
    state: 'finished',
    summary: { total: 300, passed: 40, failed: 260, version: '1.0.3' },
    ...overrides,
  };
  fs.writeFileSync(path.join(directory, 'run.log'), JSON.stringify(report));
  return directory;
}

function runSummary(directory, exitCode, timings = {}) {
  const summaryPath = path.join(directory, 'summary.md');
  const { status } = spawnSync(process.execPath,
    [path.join(__dirname, 'lrs-conformance-summary.cjs'), directory, exitCode, '1.0.3'],
    { encoding: 'utf8', env: { ...process.env, ...timings, GITHUB_STEP_SUMMARY: summaryPath } });
  return { status, summary: fs.readFileSync(summaryPath, 'utf8') };
}

const completedTimings = {
  LRS_WARMUP_START: '100.01',
  LRS_WARMUP_END: '100.24',
  LRS_RUNNER_START: '100.26',
  LRS_RUNNER_END: '170.36',
  LRS_TIMING_END: '170.91',
  LRS_CONFORMANCE_EXIT: '0',
};

test('reports failures informationally, including wrapped upstream exit codes', t => {
  assert.equal(summarise(fixture(t), 4, '1.0.3'), '**Passed: 40 · Failed: 260**\n');
});

test('reports an all-passing run', t => {
  const directory = fixture(t, {
    summary: { total: 10, passed: 10, failed: 0, version: '1.0.3' },
  });
  assert.equal(summarise(directory, 0, '1.0.3'), '**Passed: 10 · Failed: 0**\n');
});

test('makes pending or hook-blocked tests visible', t => {
  const directory = fixture(t, {
    summary: { total: 310, passed: 40, failed: 260, version: '1.0.3' },
  });
  assert.match(summarise(directory, 4, '1.0.3'), /Not run: 10 of 310/);
});

test('rejects crashed, cancelled, empty, malformed and inconsistent reports', t => {
  for (const state of ['error', 'started', 'cancelled', 'notStarted']) {
    assert.throws(() => summarise(fixture(t, { state }), 4, '1.0.3'));
  }
  for (const summary of [
    { total: 0, passed: 0, failed: 0, version: '1.0.3' },
    { total: 10, passed: 0, failed: 0, version: '1.0.3' },
    { total: 10, passed: 11, failed: 0, version: '1.0.3' },
    { total: 10, passed: null, failed: 1, version: '1.0.3' },
    { total: 10, passed: -1, failed: 1, version: '1.0.3' },
    { total: 10, passed: 9.5, failed: 0.5, version: '1.0.3' },
    { total: 300, passed: 40, failed: 260, version: '2.0.0' },
    undefined,
  ]) {
    assert.throws(() => summarise(fixture(t, { summary }), 4, '1.0.3'));
  }
  for (const exitCode of [0, 1, 124, 137, 256, NaN]) {
    assert.throws(() => summarise(fixture(t), exitCode, '1.0.3'));
  }
});

test('rejects missing, truncated or multiple result logs', t => {
  const directory = fixture(t);
  fs.writeFileSync(path.join(directory, 'run.log'), '{');
  assert.throws(() => summarise(directory, 4, '1.0.3'));
  fs.unlinkSync(path.join(directory, 'run.log'));
  assert.throws(() => summarise(directory, 4, '1.0.3'));
  fs.writeFileSync(path.join(directory, 'one.log'), '{}');
  fs.writeFileSync(path.join(directory, 'two.log'), '{}');
  assert.throws(() => summarise(directory, 4, '1.0.3'));
  assert.throws(() => summarise(path.join(directory, 'missing'), 4, '1.0.3'));
});

test('CLI writes the Actions summary and fails only for runner/report errors', t => {
  assert.deepEqual(runSummary(fixture(t), '4'), {
    status: 0, summary: '**Passed: 40 · Failed: 260**\n',
  });
  const { status, summary } = runSummary(fixture(t), '1');
  assert.equal(status, 1);
  assert.match(summary, /Conformance run incomplete/);
  assert.doesNotMatch(summary, /wall time|warm-up|seconds/);
});

test('CLI adds timings in seconds after passed, failed and not-run counts', t => {
  const directory = fixture(t, {
    summary: { total: 310, passed: 40, failed: 260, version: '1.0.3' },
  });
  assert.deepEqual(runSummary(directory, '4', completedTimings), {
    status: 0,
    summary: '**Passed: 40 · Failed: 260**\n\n'
      + 'Not run: 10 of 310 discovered tests (pending or blocked by failed hooks).\n\n'
      + '- LRS warm-up: 0.23 s\n'
      + '- ADL runner wall time: 70.10 s\n'
      + '- Total conformance time after readiness: 70.35 s\n',
  });
});

test('CLI reports incomplete warm-up and total time when the runner never starts', t => {
  const { status, summary } = runSummary(fixture(t), '', {
    LRS_WARMUP_START: '100.01',
    LRS_TIMING_END: '110.02',
    LRS_CONFORMANCE_EXIT: '1',
  });
  assert.equal(status, 1);
  assert.match(summary, /Conformance run incomplete/);
  assert.match(summary, /LRS warm-up: 10\.01 s \(incomplete\)/);
  assert.match(summary, /Total conformance time after readiness: 10\.01 s \(incomplete\)/);
  assert.doesNotMatch(summary, /ADL runner wall time|\*\*Passed/);
});

test('CLI reports incomplete runner and total time for a timed-out run', t => {
  const directory = fixture(t, { state: 'started' });
  const { status, summary } = runSummary(directory, '124', completedTimings);
  assert.equal(status, 1);
  assert.match(summary, /Conformance run incomplete/);
  assert.match(summary, /LRS warm-up: 0\.23 s\n/);
  assert.match(summary, /ADL runner wall time: 70\.10 s \(incomplete\)/);
  assert.match(summary, /Total conformance time after readiness: 70\.35 s \(incomplete\)/);
});

test('CLI keeps completed counts when the workflow detects that the LRS exited', t => {
  const { status, summary } = runSummary(fixture(t), '4', {
    ...completedTimings, LRS_CONFORMANCE_EXIT: '1',
  });
  assert.equal(status, 0);
  assert.match(summary, /\*\*Passed: 40 · Failed: 260\*\*/);
  assert.match(summary, /ADL runner wall time: 70\.10 s\n/);
  assert.match(summary, /Total conformance time after readiness: 70\.35 s \(incomplete\)/);
});

test('CLI keeps report contents and invalid timing values out of the Actions summary', t => {
  const directory = fixture(t);
  const raw = 'example-credential and HTTP response body';
  fs.writeFileSync(path.join(directory, 'run.log'), raw);
  const { status, summary } = runSummary(directory, '1', {
    ...completedTimings, LRS_RUNNER_START: raw,
  });
  assert.equal(status, 1);
  assert.match(summary, /Conformance run incomplete/);
  assert.doesNotMatch(summary, /example-credential|HTTP response body|ADL runner wall time/);
});
