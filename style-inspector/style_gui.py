"""Small native human controls for the existing Selenium style inspector."""
import argparse
import json
from pathlib import Path
import tkinter as tk
from tkinter import filedialog, messagebox, ttk

from style_inspector import PROPERTIES, Inspector, LocalChrome, validate_url
from style_patch import preview, apply_approved


class StylePanel:
    def __init__(self, root, chrome="", driver="", output=""):
        self.root = root
        self.browser = self.inspector = self.pending = None
        self.review_count = 0
        root.title("TestThisPuppy | Live CSS inspector")
        root.geometry("840x790")
        root.minsize(720, 640)
        outer = ttk.Frame(root, padding=10)
        outer.pack(fill="both", expand=True)
        self.url = tk.StringVar(value="http://127.0.0.1:8000/")
        self.chrome = tk.StringVar(value=chrome)
        self.driver = tk.StringVar(value=driver)
        self.output = tk.StringVar(value=output)
        self.trust = tk.BooleanVar(value=False)
        self.headed = tk.BooleanVar(value=True)
        self.selector = tk.StringVar(value="")
        self.prop = tk.StringVar(value="color")
        self.value = tk.StringVar(value="")
        self.important = tk.BooleanVar(value=False)
        self.source_root = tk.StringVar(value="")
        self.stylesheet = tk.StringVar(value="")
        self.status = tk.StringVar(value="Choose an authorized local test app. No source is edited by preview.")
        top = ttk.LabelFrame(outer, text="1. Open a separate local test browser", padding=8)
        top.pack(fill="x")
        self.field(top, 0, "Loopback URL", self.url)
        self.field(top, 1, "Chrome executable", self.chrome, lambda: self.pick(self.chrome, False))
        self.field(top, 2, "ChromeDriver", self.driver, lambda: self.pick(self.driver, False))
        self.field(top, 3, "New output folder", self.output)
        ttk.Checkbutton(top, text="I trust and authorize this local test app", variable=self.trust).grid(row=4,column=0,columnspan=2,sticky="w")
        ttk.Checkbutton(top, text="Show dedicated Chrome", variable=self.headed).grid(row=5,column=0,columnspan=2,sticky="w")
        self.open_button = ttk.Button(top,text="Open test browser",command=lambda:self.attempt(self.open_browser))
        self.open_button.grid(row=4,column=2,rowspan=2,sticky="e")
        middle = ttk.LabelFrame(outer,text="2. Inspect and experiment (temporary)",padding=8)
        middle.pack(fill="x",pady=7)
        self.field(middle,0,"CSS selector",self.selector)
        ttk.Button(middle,text="Select / inspect",command=lambda:self.attempt(self.select)).grid(row=0,column=2)
        ttk.Label(middle,text="Property").grid(row=1,column=0,sticky="w")
        ttk.Combobox(middle,textvariable=self.prop,values=PROPERTIES,state="readonly").grid(row=1,column=1,sticky="ew",padx=6)
        ttk.Label(middle,text="Value").grid(row=2,column=0,sticky="w")
        ttk.Entry(middle,textvariable=self.value).grid(row=2,column=1,sticky="ew",padx=6)
        ttk.Checkbutton(middle,text="!important",variable=self.important).grid(row=2,column=2)
        ttk.Button(middle,text="Preview change",command=lambda:self.attempt(self.change)).grid(row=3,column=0,sticky="ew")
        ttk.Button(middle,text="Restore inline style",command=lambda:self.attempt(self.restore)).grid(row=3,column=1,sticky="ew",padx=6)
        ttk.Button(middle,text="Export proposal",command=lambda:self.attempt(self.export)).grid(row=3,column=2,sticky="ew")
        lower = ttk.LabelFrame(outer,text="3. Review exact source edit and approve (optional)",padding=8)
        lower.pack(fill="x")
        self.field(lower,0,"Source project root",self.source_root,lambda:self.pick(self.source_root,True))
        self.field(lower,1,"Relative .css file",self.stylesheet)
        ttk.Button(lower,text="Review append-only CSS patch",command=lambda:self.attempt(self.review)).grid(row=2,column=0,columnspan=2,sticky="ew")
        self.apply_button=ttk.Button(lower,text="Approve and verify",state="disabled",command=lambda:self.attempt(self.apply))
        self.apply_button.grid(row=2,column=2,sticky="ew",padx=6)
        self.detail=tk.Text(outer,height=10,wrap="word",font=("Consolas",10))
        self.detail.pack(fill="both",expand=True,pady=7)
        ttk.Label(outer,textvariable=self.status,wraplength=800,justify="left").pack(fill="x")
        root.protocol("WM_DELETE_WINDOW",self.close)

    def field(self,parent,row,label,var,picker=None):
        parent.columnconfigure(1,weight=1)
        ttk.Label(parent,text=label).grid(row=row,column=0,sticky="w")
        ttk.Entry(parent,textvariable=var).grid(row=row,column=1,sticky="ew",padx=6,pady=2)
        if picker:
            ttk.Button(parent,text="Browse",command=picker).grid(row=row,column=2,sticky="ew")

    def pick(self,var,directory):
        value=filedialog.askdirectory(parent=self.root) if directory else filedialog.askopenfilename(parent=self.root)
        if value:
            var.set(value)

    def show(self,value):
        self.detail.delete("1.0",tk.END)
        self.detail.insert("1.0",value if isinstance(value,str) else json.dumps(value,indent=2))

    def attempt(self,operation):
        self.status.set("Working in the dedicated test browser...")
        self.root.update_idletasks()
        try:
            operation()
        except Exception as exc:
            self.status.set(str(exc).split("\n",1)[0])

    def invalidate(self):
        self.pending=None
        self.apply_button.configure(state="disabled")

    def ensure(self):
        if self.inspector is None:
            raise RuntimeError("Open an authorized local test browser first.")

    def open_browser(self):
        if not self.trust.get():
            raise ValueError("Confirm that this is an authorized local test app.")
        validate_url(self.url.get())
        if not self.output.get() or Path(self.output.get()).exists():
            raise ValueError("Choose a new output folder for the evidence.")
        self.close_browser()
        self.invalidate()
        self.browser=LocalChrome(self.driver.get(),self.chrome.get(),self.headed.get())
        try:
            self.inspector=Inspector(self.browser.driver,self.url.get(),self.output.get())
        except Exception:
            self.close_browser()
            raise
        self.status.set("Dedicated browser ready. Enter a unique CSS selector.")

    def select(self):
        self.ensure()
        self.invalidate()
        data=self.inspector.select(self.selector.get())
        self.show(data)
        self.status.set("Element selected. Inspect computed and inline styles. Screenshot: "+data["screenshot"])

    def change(self):
        self.ensure()
        self.invalidate()
        data=self.inspector.set(self.prop.get(),self.value.get(),self.important.get())
        self.show(data)
        self.status.set(f"Temporary only: {data['beforeComputed']} → {data['afterComputed']}. Screenshot: {data['screenshot']}")

    def restore(self):
        self.ensure()
        self.invalidate()
        self.show(self.inspector.restore())
        self.status.set("Original inline style restored. Source untouched.")

    def export(self):
        self.ensure()
        result=self.inspector.export()
        self.show(result)
        self.status.set("CSS proposal and manifest saved to "+str(self.inspector.output)+". Source untouched.")
        return result

    def review(self):
        self.ensure()
        self.invalidate()
        exported=self.inspector.export()
        manifest=self.inspector.output/exported["manifest"]
        evidence=json.loads(manifest.read_text(encoding="utf-8"))
        self.review_count+=1
        receipt=self.inspector.output/f"source-review-{self.review_count:03d}.json"
        root=Path(self.source_root.get())
        if not root.is_absolute():
            raise ValueError("Choose an absolute source project root.")
        approval=preview(str(root.resolve()),self.stylesheet.get(),evidence,receipt)
        package=json.loads(receipt.read_text(encoding="utf-8"))
        self.pending=(receipt,approval,package["review"])
        self.show("Approval SHA-256: "+approval+"\n\n"+package["review"]["diff"])
        self.apply_button.configure(state="normal")
        self.status.set("Review exact diff. Source untouched; only this digest may be approved.")

    def apply(self):
        self.ensure()
        if self.pending is None:
            raise RuntimeError("Review the exact patch first.")
        receipt,approval,review=self.pending
        info=review["root"]+"\\"+review["stylesheet"]+"\n\n"+review["diff"]+"\nSHA-256: "+approval
        if not messagebox.askyesno("Approve exact CSS source edit?",info+"\n\nApply and verify in fresh local Chrome?",parent=self.root):
            self.status.set("Not approved. No source changed.")
            return
        self.invalidate()
        self.inspector.restore()
        result=apply_approved(receipt,approval,self.inspector.output/f"source-apply-{self.review_count:03d}",
                              self.driver.get(),self.chrome.get())
        if result["outcome"]=="applied-and-verified":
            # Re-open the dedicated preview after persisted verification.
            selected=self.inspector.selector
            self.inspector.element=None
            self.inspector.driver.get(self.inspector.url)
            self.inspector.guard()
            self.inspector.select(selected)
        self.show(result)
        self.status.set(result["outcome"]+". See actual expected/observed checks and backup in receipt.json.")

    def close_browser(self):
        if self.inspector is not None and self.inspector.element is not None:
            try: self.inspector.restore()
            except Exception: pass
        if self.browser is not None:
            self.browser.close()
        self.browser=self.inspector=None

    def close(self):
        self.close_browser()
        self.root.destroy()


def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("--chrome",default="")
    p.add_argument("--driver",default="")
    p.add_argument("--output",default="")
    args=p.parse_args()
    root=tk.Tk()
    StylePanel(root,args.chrome,args.driver,args.output)
    root.mainloop()


if __name__=="__main__":
    main()
