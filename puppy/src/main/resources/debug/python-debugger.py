"""Local Python debugger adapter. Only reviewed project code executes, never evaluated expressions."""
import bdb
import contextlib
import json
import io
import os
import runpy
import sys
import threading
import traceback
import unittest
from pathlib import Path

ROOT = Path(sys.argv[1]).resolve()
SOURCE = Path(sys.argv[2]).resolve()
LINE = int(sys.argv[3])
MODE = sys.argv[4]
STATE = dict(status="starting", source=str(SOURCE), line=LINE, column=0,
             variables=[], output="", message="Starting Python debugger")
PROTOCOL = sys.stdout
COMMANDS = sys.stdin
LOCK = threading.Lock()
HIT = False

def emit(status=None, message=None):
    with LOCK:
        if status:
            STATE["status"] = status
        if message:
            STATE["message"] = message
        PROTOCOL.write(json.dumps(STATE, ensure_ascii=True) + "\n")
        PROTOCOL.flush()

class Output:
    def write(self, text):
        if text:
            STATE["output"] = (STATE["output"] + str(text))[-32000:]
            emit()
        return len(text)
    def flush(self):
        pass

def in_root(filename):
    try:
        path = Path(filename).resolve()
        return path if path.is_file() and path.is_relative_to(ROOT) else None
    except (OSError, ValueError):
        return None

def safe_value(value):
    # Exact built-in types only; no repr, property access, descriptors or user methods.
    if type(value) in (str, int, float, bool, type(None)):
        return str(value)[:300]
    return None

class Debugger(bdb.Bdb):
    def user_line(self, frame):
        global HIT
        file = in_root(frame.f_code.co_filename)
        if not HIT and (file != SOURCE or frame.f_lineno != LINE):
            self.set_continue()
            return
        if file is None:
            self.set_step()
            return
        HIT = True
        local_values = []
        for name, value in frame.f_locals.items():
            val = safe_value(value)
            if val is not None:
                local_values.append(dict(name=name, value=val))
            elif type(value) is dict:
                count = 0
                for key, member in value.items():
                    if type(key) is not str:
                        continue
                    mv = safe_value(member)
                    if mv is not None:
                        local_values.append(dict(name=(name + "." + key)[:140], value=mv))
                        count += 1
                    if count >= 12 or len(local_values) >= 100:
                        break
            if len(local_values) >= 100:
                break
        STATE.update(source=str(file), line=frame.f_lineno, column=0, variables=local_values)
        emit("paused", "Paused at " + str(file) + ":" + str(frame.f_lineno))
        action = COMMANDS.readline().strip()
        STATE["variables"] = []
        if action == "stepInto":
            emit("running", "Stepping into"); self.set_step()
        elif action == "stepOver":
            emit("running", "Stepping over"); self.set_next(frame)
        elif action == "resume":
            emit("running", "Running"); self.set_continue()
        else:
            emit("stopped", "Stopped by developer"); self.set_quit()

def execute():
    if MODE == "script":
        runpy.run_path(str(SOURCE), run_name="__main__")
    else:
        suite = unittest.defaultTestLoader.discover(str(ROOT))
        result = unittest.TextTestRunner(stream=sys.stderr, verbosity=2).run(suite)
        if not result.wasSuccessful():
            raise SystemExit(1)
        if result.testsRun == 0:
            raise RuntimeError("unittest discovery found no tests")

def timeout():
    emit("error", "Debugger session exceeded five minutes")
    os._exit(1)

def main():
    if not ROOT.is_dir() or not SOURCE.is_file() or not SOURCE.is_relative_to(ROOT) or SOURCE.suffix != ".py":
        raise RuntimeError("Select a Python file inside the trusted project")
    if not 1 <= LINE <= 1000000 or MODE not in ("script", "test"):
        raise RuntimeError("Invalid breakpoint or debug mode")
    sys.path.insert(0, str(ROOT))
    if SOURCE.parent != ROOT:
        sys.path.insert(0, str(SOURCE.parent))
    debug = Debugger()
    error = debug.set_break(str(SOURCE), LINE)
    if error:
        raise RuntimeError(error)
    emit("running", "Running to breakpoint")
    out = Output()
    sys.stdin = io.StringIO('')
    with contextlib.redirect_stdout(out), contextlib.redirect_stderr(out):
        try:
            debug.runcall(execute)
        except SystemExit as exc:
            if STATE["status"] != "stopped":
                emit("finished", "Python exited: " + str(exc.code))
            return
        except Exception:
            traceback.print_exc()
            emit("error", "Python raised an exception"); return
    if STATE["status"] != "stopped":
        emit("finished", "Python exited: 0" if HIT else "Python exited: 0; no breakpoint hit")

timer = threading.Timer(300, timeout)
timer.daemon = True
timer.start()
try:
    main()
except Exception as exc:
    emit("error", str(exc))
finally:
    timer.cancel()
