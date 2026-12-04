// Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
'use strict';

const fs = require('node:fs');
const path = require('node:path');

function summarise(directory, exitCode, version) {
  const files = fs.readdirSync(directory).filter(file => file.endsWith('.log'));
  if (files.length !== 1) {
    throw new Error('Expected exactly one ADL result log from a fresh run.');
  }
  const report = JSON.parse(fs.readFileSync(path.join(directory, files[0]), 'utf8'));
  const { total, passed, failed, version: actualVersion } = report.summary || {};
  if (report.state !== 'finished' || actualVersion !== version
      || ![total, passed, failed].every(value => Number.isSafeInteger(value) && value >= 0)
      || total === 0 || passed + failed === 0 || passed + failed > total) {
    throw new Error('ADL did not produce a completed, non-empty report for the requested xAPI version.');
  }
  // The upstream CLI exits with the failure count; process exit codes wrap at 256.
  if (!Number.isInteger(exitCode) || exitCode < 0 || exitCode > 255
      || exitCode !== failed % 256) {
    throw new Error(`ADL runner exit code ${exitCode} does not match its result report.`);
  }

  let summary = `**Passed: ${passed} · Failed: ${failed}**\n`;
  const notRun = total - passed - failed;
  if (notRun > 0) {
    summary += `\nNot run: ${notRun} of ${total} discovered tests (pending or blocked by failed hooks).\n`;
  }
  return summary;
}

function formatTimings(env, reportComplete) {
  const {
    LRS_WARMUP_START: warmupStart, LRS_WARMUP_END: warmupEnd,
    LRS_RUNNER_START: runnerStart, LRS_RUNNER_END: runnerEnd,
    LRS_TIMING_END: stepEnd, LRS_CONFORMANCE_EXIT: stepExit,
  } = env;
  const runnerComplete = runnerEnd && reportComplete;
  const phases = [
    ['LRS warm-up', warmupStart, warmupEnd || stepEnd, warmupEnd],
    ['ADL runner wall time', runnerStart, runnerEnd || stepEnd, runnerComplete],
    ['Total conformance time after readiness', warmupStart, runnerEnd || stepEnd,
      runnerComplete && stepExit === '0'],
  ];
  const lines = [];
  for (const [label, start, end, complete] of phases) {
    if (!/^\d+\.\d{2}$/.test(start) || !/^\d+\.\d{2}$/.test(end)) {
      continue;
    }
    const seconds = Number(end) - Number(start);
    if (Number.isFinite(seconds) && seconds >= 0) {
      lines.push(`- ${label}: ${seconds.toFixed(2)} s${complete ? '' : ' (incomplete)'}\n`);
    }
  }
  return lines.length ? `\n${lines.join('')}` : '';
}

if (require.main === module) {
  const [directory, exitCode, version] = process.argv.slice(2);
  let summary;
  try {
    if (!exitCode) {
      throw new Error('ADL runner did not return an exit code.');
    }
    summary = summarise(directory, Number(exitCode), version);
  } catch (error) {
    console.error(`Conformance run failed: ${error.message}`);
    summary = '**Conformance run incomplete.** No reliable pass/fail counts are available. See the detailed results artefact.\n';
    process.exitCode = 1;
  }
  summary += formatTimings(process.env, !process.exitCode);
  if (!process.exitCode) {
    console.log(summary);
  }
  if (process.env.GITHUB_STEP_SUMMARY) {
    fs.appendFileSync(process.env.GITHUB_STEP_SUMMARY, summary);
  }
}

module.exports = { summarise };
