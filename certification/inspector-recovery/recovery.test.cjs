"use strict";
const {test} = require("node:test");
const assert = require("node:assert/strict");
const {spawn} = require("node:child_process");
const {createInterface} = require("node:readline");
const path = require("node:path");
const adapter = process.env.TTP_PROBE_ADAPTER;
assert.ok(adapter, "An exact local Node debugger adapter must be selected.");

// Purpose: Exercise the actual adapter and a real Node child, dropping selected real protocol replies.
// Arguments: dropCount (number), acknowledgement count to drop. Return: Promise of observed transcript.
function exercise(dropCount) {
  return new Promise((resolve, reject) => {
    const child = spawn(process.execPath, [
      "--require", path.join(__dirname, "drop-inspector-response.cjs"),
      adapter, __dirname, path.join(__dirname, "debuggee.cjs"), "4", "script"
    ], {cwd: __dirname, env: {...process.env, TTP_PROBE_DROP_COUNT: String(dropCount)}, windowsHide: true});
    const states = [];
    let stderr = "";
    let resumed = false;
    const timer = setTimeout(() => {
      child.stdin.write("stop\n");
      setTimeout(() => { if (child.exitCode === null) child.kill(); }, 1000).unref();
      reject(new Error("Actual adapter did not terminate within 25 seconds"));
    }, 25000);
    child.stderr.on("data", chunk => { stderr += chunk.toString(); });
    createInterface({input: child.stdout}).on("line", line => {
      const state = JSON.parse(line);
      states.push(state);
      if (state.status === "paused" && !resumed) {
        resumed = true;
        child.stdin.write("resume\n");
      }
    });
    child.on("error", error => { clearTimeout(timer); reject(error); });
    child.on("close", () => { clearTimeout(timer); resolve({states, stderr}); });
  });
}

// Purpose: Count observable transport events. Arguments: text (string), value (string).
// Return: number of event lines matching the exact prefix.
function count(text, value) {
  return text.split(/\r?\n/).filter(line => line.startsWith(value)).length;
}

test("real Inspector recovers from exactly one lost Runtime.enable acknowledgement", async () => {
  const {states, stderr} = await exercise(1);
  assert.equal(count(stderr, "DROPPED REAL Runtime.enable ACK "), 1, stderr);
  assert.equal(count(stderr, "REQUEST Runtime.enable"), 2, stderr);
  assert.equal(count(stderr, "REQUEST Runtime.runIfWaitingForDebugger"), 1, stderr);
  assert.ok(states.some(state => state.message === "Runtime inspection timed out; retrying once"));
  const paused = states.find(state => state.status === "paused");
  assert.equal(paused?.line, 4, JSON.stringify(states));
  assert.ok(paused.variables.some(value => value.name === "count" && value.value === "4"));
  assert.ok(paused.variables.some(value => value.name === "price" && value.value === "7"));
  assert.ok(states.some(state => state.status === "finished" && state.output.includes("28")));
  assert.equal(count(stderr, "REQUEST Debugger.resume"), 2, stderr);
  // One initial runtime pause and one intentional user resume.
});

test("real Inspector fails boundedly if both initialization acknowledgements are lost", async () => {
  const {states, stderr} = await exercise(2);
  assert.equal(count(stderr, "DROPPED REAL Runtime.enable ACK "), 2, stderr);
  assert.equal(count(stderr, "REQUEST Runtime.enable"), 2, stderr);
  assert.equal(count(stderr, "REQUEST Runtime.runIfWaitingForDebugger"), 0, stderr);
  assert.ok(states.some(state => state.status === "error" && state.message === "Runtime.enable timed out"));
  assert.ok(!states.some(state => state.status === "paused" || state.status === "finished"));
});