"""Real local workbench UI smoke. No external browsing or dependency downloads.

Run after compiling the candidate. Supply the fresh Maven classes directory and an
unused output directory; creates only disposable test projects and local run files.
"""
import argparse, json, os, pathlib, re, socket, subprocess, time, traceback
from selenium import webdriver
from selenium.webdriver.chrome.options import Options
from selenium.webdriver.chrome.service import Service
from selenium.webdriver.common.by import By
from selenium.webdriver.support.ui import Select, WebDriverWait
from selenium.webdriver.support import expected_conditions as EC

parser=argparse.ArgumentParser()
parser.add_argument("--classes",required=True)
parser.add_argument("--output",required=True)
parser.add_argument("--chromedriver",required=True)
args=parser.parse_args()
root=pathlib.Path(__file__).resolve().parents[1]
out=pathlib.Path(args.output).resolve(); out.mkdir(parents=True,exist_ok=False)
classes=pathlib.Path(args.classes).resolve()
assert (classes/"com/testthispuppy/WebApp.class").is_file(), "Compile the current candidate first."
dependency=root/"puppy/target/dependency"
assert dependency.is_dir(), "Existing resolved Maven classpath required."
fixtures={
 "good": ("node --test", "const {test}=require('node:test'); const assert=require('node:assert/strict'); test('sum',()=>assert.equal(2+3,5));", "true"),
 "mixed": ("node --test", "const {test}=require('node:test'); const assert=require('node:assert/strict'); test('sum',()=>assert.equal(2+3,5)); test.skip('required coverage',()=>{});", "false"),
 "noop": ('node -e "console.log(123)"', None, "false"),
 "bad": ("node --test", "const {test}=require('node:test'); const assert=require('node:assert/strict'); test('sum',()=>assert.equal(2+3,6));", "false"),
}
for name,(script,source,_) in fixtures.items():
 folder=out/name;folder.mkdir();
 (folder/"package.json").write_text(json.dumps({"name":"ttp-ui-"+name,"version":"1.0.0","scripts":{"test":script}}))
 (folder/"index.js").write_text("module.exports = (a, b) => a + b;\n")
 if source is not None:(folder/"case.test.js").write_text(source)
with socket.socket() as sock:
 sock.bind(("127.0.0.1",0)); port=sock.getsockname()[1]
log=out/"workbench.log"
cp=os.pathsep.join([str(classes),str(dependency/"*")])
proc=None; driver=None; results=[]
try:
 with log.open("wb") as stream:
  proc=subprocess.Popen(["java",f"-Dttp.web.runs={out/'runs'}","-cp",cp,"com.testthispuppy.PuppyRun","web","--no-open","--port",str(port)],cwd=root,stdout=stream,stderr=subprocess.STDOUT,creationflags=getattr(subprocess,"CREATE_NO_WINDOW",0))
 start=time.monotonic(); url=None
 while time.monotonic()-start<30:
  if proc.poll() is not None:raise RuntimeError("Workbench stopped; see local log")
  m=re.search(r"Open: (http://127\.0\.0\.1:\d+/#\w+)",log.read_text(encoding="utf-8",errors="replace"))
  if m: url=m.group(1);break
  time.sleep(.2)
 if not url: raise RuntimeError("Workbench did not start")
 opts=Options(); opts.add_argument("--headless=new"); opts.add_argument("--mute-audio");opts.add_argument("--disable-background-networking");opts.add_argument("--disable-sync");opts.add_argument("--no-first-run"); opts.add_argument("--window-size=1440,900"); opts.add_argument(f"--user-data-dir={out/'chrome-profile'}")
 opts.add_argument("--host-resolver-rules=MAP * ~NOTFOUND, EXCLUDE localhost, EXCLUDE 127.0.0.1")
 driver=webdriver.Chrome(service=Service(args.chromedriver),options=opts)
 wait=WebDriverWait(driver,120)
 for name,(_,_,green) in fixtures.items():
  driver.get(url); wait.until(EC.element_to_be_clickable((By.CSS_SELECTOR,'[data-kind="project"]'))).click()
  path=wait.until(EC.visibility_of_element_located((By.ID,"localPath")));path.clear();path.send_keys(str(out/name))
  Select(driver.find_element(By.ID,"module")).select_by_value("node")
  trust=driver.find_element(By.ID,"trust")
  if not trust.is_selected():trust.click()
  for cb in driver.find_elements(By.CSS_SELECTOR,"#checksTitle ~ fieldset input[type=checkbox], label[data-option] input[type=checkbox]"):
   if cb.is_displayed() and cb.is_enabled():
    desired=cb.get_attribute("value") in ("code","unit")
    if cb.is_selected()!=desired:cb.click()
  driver.find_element(By.ID,"run").click()
  wait.until(lambda d: d.find_element(By.ID,"result").is_displayed() and d.find_element(By.ID,"status").text.startswith(("Finished","All selected","Source checks","No checks")))
  row={"fixture":name,"status":driver.find_element(By.ID,"status").text,"coverage":driver.find_element(By.ID,"coverageStatus").text,"green":driver.find_element(By.ID,"progress").get_attribute("data-green"),"findings":driver.find_element(By.ID,"findings").text,"nativeNotice":driver.find_element(By.ID,"nativeCounts").text}
  if green=="true":
   assert row["green"]=="true" and "confirmed" in row["coverage"].lower(), row
  else:
   assert row["green"]=="false",row
  if name=="mixed":assert "skipped: 1" in row["findings"].lower() and "incomplete" in row["status"].lower(),row
  if name=="noop":assert "not confirmed" in row["findings"].lower() and "unverified" in row["status"].lower(),row
  if name=="bad":assert "fail" in row["status"].lower(),row
  results.append(row); driver.save_screenshot(str(out/(name+".png")))
  print(name,row["status"],row["green"],flush=True)
finally:
 if driver is not None: driver.quit()
 if proc is not None and proc.poll() is None:
  proc.terminate()
  try:proc.wait(timeout=10)
  except subprocess.TimeoutExpired:proc.kill();proc.wait()
 (out/"ui-results.json").write_text(json.dumps(results,indent=2),encoding="utf-8")
