import hashlib, json, pathlib, subprocess, tempfile, zipfile, sys
apk=pathlib.Path("probe/build/outputs/apk/debug/probe-debug.apk")
mode=sys.argv[1] if len(sys.argv)>1 else "combined"
data={"probe_only":True,"mode":mode,"apk_bytes":apk.stat().st_size,"apk_sha256":hashlib.sha256(apk.read_bytes()).hexdigest(),"native_libraries":[]}
with zipfile.ZipFile(apk) as z, tempfile.TemporaryDirectory() as td:
    assert z.testzip() is None
    data["zip_entry_compressed_bytes"]=sum(i.compress_size for i in z.infolist())
    data["container_overhead_bytes"]=data["apk_bytes"]-data["zip_entry_compressed_bytes"]
    data["dex_compressed_bytes"]=sum(x.compress_size for x in z.infolist() if x.filename.startswith("classes") and x.filename.endswith(".dex"))
    for item in z.infolist():
        if item.filename.startswith("lib/") and item.filename.endswith(".so"):
            path=pathlib.Path(td)/pathlib.Path(item.filename).name
            path.write_bytes(z.read(item))
            elf=subprocess.run(["readelf","-lW",str(path)],check=True,capture_output=True,text=True).stdout
            align=[line.split()[-1] for line in elf.splitlines() if line.strip().startswith("LOAD ")]
            data["native_libraries"].append({"path":item.filename,"bytes":item.file_size,"compressed_bytes":item.compress_size,"load_segment_align":align,"all_load_segments_16k_or_more":bool(align) and all(int(a,16)>=16384 for a in align)})
    if mode!="pdf-only":
        assert data["native_libraries"], "No native OCR libraries in probe"
    else:
        assert not data["native_libraries"], "Unexpected OCR native library in PDF-only probe"
print(json.dumps(data,indent=2))
