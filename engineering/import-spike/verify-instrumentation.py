import json, pathlib, re, sys
root=pathlib.Path("reports")
raw=(root/"instrumentation-raw.txt").read_text(errors="replace")
expected={
 "noActiveNetwork","noNetworkPermission","positionedTextPdf","arabicCompatibility",
 "multiPageRosterTextFirst","mergedTimetableCells",
 "sharedArabicMultipage","sharedMergedAndOverflow","sharedInvalidAndEncrypted"
}
current={}
results=[]
for line in raw.splitlines():
    if line.startswith("INSTRUMENTATION_STATUS: "):
        key,sep,value=line[len("INSTRUMENTATION_STATUS: "):].partition("=")
        if sep: current[key]=value
    elif line.startswith("INSTRUMENTATION_STATUS_CODE: "):
        code=int(line.split(": ",1)[1])
        if code!=1: results.append({"class":current.get("class"),"test":current.get("test"),"code":code})
        current={}
observed={r["test"] for r in results}
summary={"scope":"PDF_ONLY_RECOVERY_OCR_NOT_RUN_SECURITY_BLOCKED","shell_exit":int(sys.argv[1]),"expected":sorted(expected),"results":results,"terminal_ok":bool(re.search(r"OK \(9 tests?\)",raw)),"terminal_code":re.findall(r"INSTRUMENTATION_CODE: (-?\d+)",raw)}
(root/"instrumentation-summary.json").write_text(json.dumps(summary,indent=2))
print(json.dumps(summary,indent=2))
assert summary["shell_exit"]==0 and len(results)==len(expected) and observed==expected and all(r["code"]==0 for r in results) and summary["terminal_ok"] and summary["terminal_code"]==["-1"],"Feasibility tests did not pass completely"
