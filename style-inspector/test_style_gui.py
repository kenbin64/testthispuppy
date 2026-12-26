"""Hidden native Tk controls driving actual local Selenium; disposable fixture only."""
import functools
import http.server
import json
import os
from pathlib import Path
import tempfile
import threading
import tkinter as tk
from tkinter import ttk
import unittest
from unittest.mock import patch
from style_gui import StylePanel

CHROME=os.environ.get("TTP_STYLE_CHROME")
DRIVER=os.environ.get("TTP_STYLE_DRIVER")
OUT=os.environ.get("TTP_STYLE_GUI_QA")

class Quiet(http.server.SimpleHTTPRequestHandler):
    def log_message(self,*_): pass

def find_button(root,label):
    for widget in root.winfo_children():
        if isinstance(widget,ttk.Button) and widget.cget("text")==label:
            return widget
        child=find_button(widget,label)
        if child is not None:return child
    return None

@unittest.skipUnless(CHROME and DRIVER,"Specify installed local browser and driver")
class NativePanelTest(unittest.TestCase):
    def test_actual_native_controls_review_and_approve(self):
        root_path=Path(OUT).resolve() if OUT else Path(tempfile.mkdtemp(prefix="ttp-style-gui-")).resolve()
        if OUT: root_path.mkdir(parents=True,exist_ok=False)
        fixture=root_path/"fixture";fixture.mkdir()
        css=fixture/"test.css"
        original=b"#test { color: rgb(20, 30, 40); }\n"
        css.write_bytes(original)
        (fixture/"index.html").write_text('<!doctype html><link rel="stylesheet" href="test.css"><p id="test">Local UI fixture</p>',encoding="utf-8")
        server=http.server.ThreadingHTTPServer(("127.0.0.1",0),functools.partial(Quiet,directory=str(fixture)))
        server.daemon_threads=True
        threading.Thread(target=server.serve_forever,daemon=True).start()
        self.addCleanup(server.server_close);self.addCleanup(server.shutdown)
        tkroot=tk.Tk();tkroot.withdraw()
        panel=StylePanel(tkroot,CHROME,DRIVER,str(root_path/"evidence"))
        try:
            panel.url.set(f"http://127.0.0.1:{server.server_port}/")
            panel.headed.set(False)
            panel.open_button.invoke()
            self.assertIn("Confirm",panel.status.get())
            panel.trust.set(True);panel.open_button.invoke()
            self.assertIn("ready",panel.status.get())
            panel.selector.set("#test")
            find_button(tkroot,"Select / inspect").invoke()
            self.assertIn("selected",panel.status.get())
            panel.prop.set("color");panel.value.set("#0055aa")
            find_button(tkroot,"Preview change").invoke()
            self.assertIn("Temporary only",panel.status.get())
            self.assertEqual(panel.inspector.inspect()["computed"]["color"],"rgb(0, 85, 170)")
            self.assertEqual(css.read_bytes(),original)
            panel.source_root.set(str(fixture));panel.stylesheet.set("test.css")
            find_button(tkroot,"Review append-only CSS patch").invoke()
            self.assertIsNotNone(panel.pending)
            self.assertIn("color: #0055aa;",panel.detail.get("1.0",tk.END))
            self.assertEqual(css.read_bytes(),original)
            with patch("style_gui.messagebox.askyesno",return_value=False):
                panel.apply_button.invoke()
            self.assertEqual(css.read_bytes(),original)
            self.assertIn("Not approved",panel.status.get())
            # This yes is ONLY the test's explicit mock human approval for disposable CSS.
            with patch("style_gui.messagebox.askyesno",return_value=True):
                panel.apply_button.invoke()
            self.assertIn("applied-and-verified",panel.status.get(),panel.status.get())
            self.assertIn(b"color: #0055aa;",css.read_bytes())
            self.assertEqual(panel.inspector.inspect()["computed"]["color"],"rgb(0, 85, 170)")
            self.assertEqual(panel.inspector.inspect()["inlineAttribute"],None)
            receipt=json.loads((root_path/"evidence"/"source-apply-001"/"receipt.json").read_text())
            self.assertTrue(receipt["checks"][0]["passed"])
            print("Hidden Tk controls + real local Chrome evidence:",root_path)
        finally:
            panel.close()

if __name__=="__main__":
    unittest.main(verbosity=2)
