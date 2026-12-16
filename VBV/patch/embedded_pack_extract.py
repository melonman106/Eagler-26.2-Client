def extract_resource_pack(zippath, mod_id):
    icon_destination = GENERATED_PACK_ICON_ROOT / mod_id
    if icon_destination.exists():
        shutil.rmtree(icon_destination)
    icon_destination.mkdir(parents=True, exist_ok=True)
    pack_root = RESOURCE_ROOT / "vbvclient_packs" / mod_id
    if pack_root.exists():
        shutil.rmtree(pack_root)
    pack_root.mkdir(parents=True, exist_ok=True)

    with zipfile.ZipFile(zippath) as zf:
        names = [n.replace("\\", "/") for n in zf.namelist()]
        root = find_zip_root(names)
        description = read_pack_metadata(zf, root)
        pack_names = {n.lstrip("/") for n in names}
        extracted = 0

        for raw_name in names:
            name = raw_name.lstrip("/")
            if not name.startswith(root):
                continue
            relative = name[len(root):]
            if not relative or relative.endswith("/") or ".." in relative.split("/"):
                continue

            if relative == "pack.png":
                try:
                    with zf.open(raw_name) as src, (icon_destination / "pack.png").open("wb") as dst:
                        shutil.copyfileobj(src, dst)
                except KeyError:
                    pass
                continue
            if not relative.startswith("assets/"):
                continue
            base = relative.rsplit("/", 1)[-1]
            if base == ".DS_Store" or relative.startswith("__MACOSX/"):
                continue

            target = pack_root / relative
            target.parent.mkdir(parents=True, exist_ok=True)
            try:
                if (
                    relative.split("/")[2:3] == ["font"]
                    and relative.lower().endswith(".json")
                ):
                    vbv_font_bytes = zf.read(raw_name)
                    vbv_merge_font_definition(
                        vbv_font_bytes,
                        target,
                        mod_id + " " + relative,
                        lambda ns, path: (root + "assets/" + ns + "/" + path) in pack_names
                        or (RESOURCE_ROOT / "assets" / ns / path).is_file(),
                    )
                    if target.is_file():
                        extracted += 1
                    continue
                if (
                    relative.split("/")[2:3] == ["atlases"]
                    and relative.lower().endswith(".json")
                ):
                    vbv_atlas_bytes = zf.read(raw_name)
                    vbv_merge_atlas_definition(vbv_atlas_bytes, target, mod_id + " " + relative)
                    if target.is_file():
                        extracted += 1
                    continue
                if (
                    relative.split("/")[2:3] == ["items"]
                    and relative.lower().endswith(".json")
                ):
                    vbv_item_bytes = zf.read(raw_name)
                    vbv_clean_item_bytes = vbv_orient_shield_item_definition(
                        vbv_item_bytes, mod_id + " " + relative
                    )
                    target.write_bytes(vbv_clean_item_bytes if vbv_clean_item_bytes is not None else vbv_item_bytes)
                    extracted += 1
                    continue
                if (
                    relative.split("/")[2:3] == ["models"]
                    and relative.lower().endswith(".json")
                ):
                    vbv_model_bytes = zf.read(raw_name)
                    vbv_clean_model_bytes = vbv_clean_model_definition(
                        vbv_model_bytes, mod_id + " " + relative
                    )
                    if vbv_clean_model_bytes is None:
                        target.write_bytes(vbv_model_bytes)
                        extracted += 1
                    elif vbv_clean_model_bytes:
                        target.write_bytes(vbv_clean_model_bytes)
                        extracted += 1
                    continue
                with zf.open(raw_name) as src, target.open("wb") as dst:
                    shutil.copyfileobj(src, dst)
                extracted += 1
            except KeyError:
                continue

        if extracted == 0:
            raise SystemExit(f"{zippath.name}: ZIP contains no supported resource-pack assets")
        return description
