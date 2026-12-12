# How Sodium and Voxy work: reference notes

These notes record how Sodium and Voxy solve distant and fast terrain rendering, so VBV can borrow the
**ideas** without bundling either mod. No third-party code is copied into this repository, and none of it
is loaded by the client.

Files read:

* `sodium-fabric-0.9.4+mc26.2.zip`, SHA-256 `bfafc72a526a9d4860c26f12ed3d17726785d8828f25a65991c28d49071448c9`
* `voxy-0.2.19-beta.zip`, SHA-256 `a06e4d93db88dc22d6cde6dfe1e58d8428ae271d1f432bbb430735336f4b5c12`

Sodium is Polyform Shield 1.0.0 (source-available, not open source) and Voxy is All Rights Reserved.
Read the published source for study (Sodium's is source-available; Voxy's is published under its own
terms). Do not copy files into this project.

Both are Fabric Java mods. The browser client cannot load them: it has no Mixin/bytecode transformer, no
native-library loader and no JAR loader. See the "Intentionally not included" list in
[`../VBV/README.md`](../VBV/README.md).

## If you read only five files

1. `sodium .../vertex/format/impl/CompactChunkVertex.java` - how a 20-byte terrain vertex is packed.
2. `sodium .../region/RenderRegion.java` - how 256 sections share a few big GPU buffers.
3. `sodium .../occlusion/OcclusionCuller.java` - the section visibility walk.
4. `voxy .../WorldSection.java` and `WorldVoxilizedSectionMipper.java` - the voxel LOD data and its mip rule.
5. `voxy .../HierarchicalOcclusionTraverser.java` - the GPU node traversal (the part a browser must replace).

## In one minute

| | Sodium | Voxy |
| --- | --- | --- |
| What it changes | Replaces the chunk renderer. The world is still the normal one. | Adds a second, coarser copy of the world and renders it as LOD terrain. |
| Data | Normal 16x16x16 chunk sections, meshed. | 32x32x32 voxel sections at five LOD levels, saved to a database. |
| Draw strategy | Many section meshes packed into a few large buffers per region, then multi-draw. | A node tree plus GPU culling; indirect draw commands are built on the GPU. |
| Needs | Nothing else. | Sodium 0.9.1 or 0.9.2, OpenGL 4.5+ with `ARB_indirect_parameters` (4.6 in practice), compute shaders, int64. |
| Cost model | Less memory traffic, fewer draw calls, cheaper meshes. | Far fewer triangles and nodes for the same view distance. |

Sodium makes the **near** world cheap. Voxy makes the **far** world cheap. VBV's current LOD is closer to
Voxy in purpose, and its entity culling is closer to one small part of Sodium.

---

# Sodium 0.9.4

## Where it sits

Sodium replaces the section renderer that `LevelRenderer` normally drives. The rest of the game still
supplies chunks, block models, biomes, entities and shaders. The main classes are:

| Class | Job |
| --- | --- |
| `render/chunk/RenderSectionManager` | Owns the section list, schedules builds, holds the visible render lists, runs the occlusion culler. |
| `render/chunk/RenderSection` | One 16x16x16 section and its state (empty, built, visible, dirty, ...). |
| `render/chunk/region/RenderRegion` | Groups 8x4x8 = 256 sections and owns their shared vertex/index space. |
| `render/chunk/DefaultChunkRenderer` | Draws the visible parts of each region through the current GPU abstraction. |
| `render/chunk/vertex/format/impl/CompactChunkVertex` | The packed 20-byte vertex. |
| `render/chunk/occlusion/OcclusionCuller` | Walks the section graph and rejects hidden sections. |
| `render/chunk/compile/executor/ChunkBuilder` | Worker pool that meshes and sorts sections off the render thread. |
| `render/chunk/translucent_sorting/**` | Sorts translucent geometry and can split quads. |
| `gpu/arena/**` | Sub-allocates big GPU buffers into per-section slices. |

## Frame flow

1. **Section tracking.** Chunks add and remove `RenderSection`s. Each keeps a dirty flag and a build
   result. The builder schedules work by distance and visibility, so sections far outside the view stay
   unbuilt; that is why the first seconds after a big teleport are quiet.
2. **Build.** `ChunkBuilder` workers mesh dirty sections into a `ChunkBuildOutput`. Meshing uses the
   block model pipeline and writes the packed format directly, not vanilla's `BufferBuilder` format.
   The work is budgeted so the render thread is not starved.
3. **Upload.** The output is copied into the region's big vertex and index buffers through an arena
   allocator. Each section is a (offset, length) pair in `SectionRenderDataStorage`; there is no
   per-section `GpuBuffer` object.
4. **Cull.** `OcclusionCuller` starts at the camera's section and walks a six-way graph. Each step does a
   frustum test plus a cheap "which faces can this direction see" mask. Hidden sections are not added to
   the draw list.
5. **Sort.** Visible sections are put into front-to-back lists per render pass (solid, cutout,
   translucent, ...). Translucent sections get their own sort data, generated on a worker when needed.
6. **Draw.** `DefaultChunkRenderer` binds one region buffer and submits the visible ranges. In 0.9.4 this
   goes through Mojang's `CommandEncoder` / `RenderPass` API and a `MultiDrawBatch`, so the same code can
   target several GPU backends. One region is 256 sections, so a normal view becomes tens of draws, not
   thousands.

## The 20-byte vertex

This is the part most worth studying. Vanilla's terrain vertex is much larger. Sodium packs it like this:

| Bytes | Attribute | Encoding |
| --- | --- | --- |
| 0-7 | position | Two 32-bit integers. Each axis is quantized to 20 bits, split into high and low 10-bit parts. The local range is -8..24 blocks, so the step is 1/32768 block; models can overhang their section. |
| 8-11 | colour | RGBA8; ambient occlusion is multiplied into RGB. |
| 12-15 | texture | Two 16-bit values with a one-step bias away from the quad's texture centre, to stop bleeding at mip levels. |
| 16-19 | light and data | RGBA8: sky and block light plus material bits and a section index. |

The result is 20 bytes per vertex and one shared quad index buffer. The vertex shader unpacks the integers.
Physics, lighting and models are unchanged; only the storage and the shader input change.

## Culling and sorting details

* The graph walk is breadth-first from the camera section, with a "wide" mode for sections far away that
  only keeps the six main directions.
* The visibility mask is a 64-bit value with six bits for the six faces, so a section that is only
  reachable through a fully solid neighbour can be rejected without reading its geometry.
* Sorting is done per section, not per frame for every quad. Dynamic sorters update only when the camera
  moves enough to change the order, and `QuadSplittingMode` can split quads that straddle each other.
* `SodiumOptions.PerformanceSettings` defaults in 0.9.4 include `chunkBuilderThreads = 0` (auto),
  `useEntityCulling = true`, `useFogOcclusion = true`, `useBlockFaceCulling = true` and
  `animateOnlyVisibleTextures = true`. `QualitySettings` starts with hidden fluid culling on, improved
  fluid shaping off and nearest pixel filtering.

## What Sodium does not do

It does not create far terrain, store a world database, replace the sky or change the world format. It
only draws the sections the server sent, faster. Its wins come from memory layout, draw batching and
worker meshing, not from a new level of detail.

---

# Voxy 0.2.19

## Where it sits

Voxy is a second world representation. It copies chunk data into its own voxel sections, saves them, and
draws them with a renderer written for that data. Sodium is a hard dependency; Voxy uses Sodium's builder
threads and hooks into Sodium's world renderer.

| Class | Job |
| --- | --- |
| `common/world/WorldEngine` | One world: storage, section cache, mapper, save/load. `MAX_LOD_LAYER = 4`. |
| `common/world/WorldSection` | A 32x32x32 grid of 64-bit voxels at one LOD level. |
| `common/voxelization/VoxelizedSection` | A 16x16x16 staging buffer plus its mip chain. |
| `common/voxelization/WorldConversionFactory` | Copies a `LevelChunkSection` into voxel form. |
| `common/voxelization/WorldVoxilizedSectionMipper` | Builds the 16, 8, 4 and 2 block mip levels. |
| `common/world/service/VoxelIngestService` | Queue and worker that convert chunks. |
| `common/config/section/SectionSerializationStorage` | One compressed blob per section; talks to a storage backend. |
| `common/config/storage/**` | RocksDB, LMDB, Redis and in-memory backends. |
| `client/core/rendering/hierachical/AsyncNodeManager` | Builds and owns the render node tree off-thread. |
| `client/core/rendering/hierachical/HierarchicalOcclusionTraverser` | GPU culling walk with a Hi-Z depth pyramid. |
| `client/core/rendering/section/backend/mdic/MDICSectionRenderer` | Builds indirect draw commands and draws the sections. |

## The data model

A `WorldSection` holds `long[32768]`: 32x32x32 voxels. One voxel is a 64-bit value:

| Bits | Meaning |
| --- | --- |
| 27-46 | block-state palette id (20 bits) |
| 47-55 | biome palette id (9 bits) |
| 56-63 | light: 4 bits block light and 4 bits sky light |
| other | unused in this build |

Air is `0`. The palette itself is stored separately, so a section only stores small integer ids, not block
state objects.

There are five levels, `0` through `4`. Level 0 has one block per cell and covers 32 blocks. Each level up
halves the resolution: level 1 cells are 2 blocks, level 4 cells are 16 blocks and one level-4 section
covers 512 blocks. A node tree over these sections lets the renderer choose a level from the distance and
draw a whole 512-block area as a small mesh when it is far away.

## Ingest

1. `VoxelIngestService` takes a `LevelChunkSection`, its biome container and the two light layers.
2. `WorldConversionFactory` writes it into a reused `VoxelizedSection` (16x16x16 = 4096 longs).
3. `WorldVoxilizedSectionMipper` fills the four mip levels in the same array (512, 64, 8 and 1 cells).
   A mip cell keeps the most opaque of its eight children, so solid ground stays solid when it shrinks;
   if all children are air it averages their light instead.
4. `WorldUpdater` writes the 16x16x16 data into the level-0 32x32x32 section and updates the parent
   levels. Sections are marked dirty and put in the save queue.
5. Sections go to a saving queue with a soft cap of 5,000 tasks; the instance stops asking for more
   saves at 1,200 queued tasks.

The section cache holds 1024 sections, or 2048 when the JVM heap is at least about 4 GB. Sections that are
not in the cache are loaded from storage on demand, so far terrain does not have to stay in RAM.

## Storage

`SectionSerializationStorage` serializes one `WorldSection` to one blob (`SaveLoadSystem3`), capped at
about 512 KB, and hands it to a `StorageBackend`. Keys pack level, x, y and z into one long. The default
configuration is:

* RocksDB backend,
* ZSTD compression at level 1,
* one section per key.

LMDB, Redis and an in-memory backend are also implemented. This is a normal key-value database, not a
region file, which is what lets Voxy keep millions of far sections without loading them all.

## Rendering

Voxy does not draw one mesh per section. It builds a node tree:

* `NodeManager` keeps the tree of visible LOD nodes, their children and their geometry.
* `AsyncNodeManager` generates section geometry on a worker thread, uploads it through a stream, and keeps
  a geometry cache (the default capacity is 4 GiB).
* `HierarchicalOcclusionTraverser` runs a compute-shader breadth-first walk over the node tree. It tests
  node boxes against the camera and against a Hi-Z depth pyramid, and writes the visible node list. The
  traversal queue is capped at 200,000 nodes and does at most five iterations.
* `MDICSectionRenderer` runs compute shaders that turn the visible list into indirect draw commands:
  400,000 opaque, 100,000 translucent and 100,000 temporal slots. `glMultiDrawElementsIndirectCount`
  draws them in a few calls.

The shaders are `assets/voxy/shaders/lod/**`, with `gl46` versions for the newest path. They use
`#version 450`, SSBOs, `GL_ARB_gpu_shader_int64` and compute workgroups. A 4.5+ desktop GPU is required.
On browsers, WebGL2 is ES 3.0: no compute shaders, no 64-bit integers, no indirect count draws.

## Config defaults worth knowing

`client/config/VoxyConfig` starts with `enabled = true`, `enableRendering = true`,
`ingestEnabled = true`, `sectionRenderDistance = 16`, `subDivisionSize = 64`, and
`serviceThreads = max(core count / 1.5, 1)`. It subtracts Sodium's builder threads from its own worker
count unless `dontUseSodiumBuilderThreads` is set. Fog, SSAO and disabled-render modes are optional.

---

# What a WebGL2 client can use

| Idea | Portable to VBV? | Notes |
| --- | --- | --- |
| 20-byte packed terrain vertex | Maybe | WebGL2 supports integer attributes and `RG32UI`; check the Eagler shader translator and attribute setup first. A 28-32 byte fallback with normalized shorts is safer. |
| Region buffers instead of per-section buffers | Yes | One VBO per 16x16 chunk region (256x256 blocks). Core WebGL2 has no multi-draw; draw each region range separately. `WEBGL_multi_draw` is an optional extension. |
| Section-graph occlusion culling | Yes, on the CPU | A BFS over 16x16x16 sections is cheap in Java. VBV's current culling is entity-only. |
| Worker meshing | Limited | The client only starts mesh workers with `?workers`, and Eagler workers cannot share Java memory. Keep meshes small and transfer typed arrays. |
| Voxy 32x32x32 voxel sections | Yes, with a smaller budget | 256 KB per level-0 section (8 bytes per voxel) is too much for a browser tab at Voxy's range. Use 8x8x8 cells and a 16-bit palette id, or 4x4x4 cells only near the player. |
| Five-level voxel mips | Yes | The mip rule is simple: keep the most opaque child; average light when all children are air. |
| RocksDB + ZSTD section database | No | Use IndexedDB with typed arrays. One record per region, not per section, to keep transaction counts low. |
| Hi-Z compute traversal | No | Do a CPU frustum/occupancy walk over a quadtree or octree. WebGL2 has no compute stage. |
| Indirect multi-draw count | No | Draw regions directly; keep the draw count in the low hundreds. |
| 4 GiB GPU geometry cache | No | Browser memory and the Wasm heap are much smaller. A few tens of MB of geometry is a realistic target. |

## What VBV has now

| Piece | Current behaviour | Gap to the reference |
| --- | --- | --- |
| `VBVLodCache` | 4x4 height/colour samples per chunk, 96 bytes of saved samples per chunk (about 120 bytes in memory with the map entry), 60,000 chunk cap, 8,192 persisted. | No 3D cells, no mips, no block palette. |
| `VBVLodRenderer` | One flat-colour column mesh, 160,000 quad budget, rebuilt after 48 blocks of movement (96 while the quad budget is low). | No region buffers, no 3D side faces or section occlusion; only height-step walls. |
| `VBVLod` | Off / Low / Medium / Full, 32 / 64 / 128 chunk reach. | Range is limited by the column mesh budget. |
| `VBVEntityCulling` | Ray tests for entities only. | No section visibility graph. |
| Mesh workers | Opt-in with `?workers`. | Not used by LOD yet. |

## A realistic path for VBV

**Step 1: 3D LOD cells.** Replace the 4x4 height columns with a grid of 8x8x8-block cells. A 384-block
column then has 2x2x48 = 192 cells; at 2 bytes per cell that is 384 bytes per chunk, or about 23 MB for
60,000 chunks. Store a palette id, light and a "solid" bit. Keep the column cache as the fallback while
the new path is tested.

**Step 2: Region meshing.** Group 16x16 chunks into one region (256x256 blocks). Build only the faces
that touch air or a different material, and put the region's quads in one VBO. At 128 chunks of reach this
is 8x8 = 64 regions, which is a sane draw count for WebGL2. Rebuild one region at a time, not the world.

**Step 3: CPU culling.** Keep a small per-region occupancy grid and a quadtree of regions. Frustum-test
the regions, then the cells inside a visible region. Skip a region completely when its parent is fully
hidden behind solid cells. This is the portable part of Voxy's traversal.

**Step 4: Persistence.** Save one compressed record per region to IndexedDB, keyed by dimension, region
coordinates and a format version. Load records on demand near the player. Do not save a record for every
chunk: the transaction overhead dominates.

**Step 5: Pack and measure.** Try a packed vertex format after the geometry path works. Measure with the
existing FPS meter and `Copy Perf Report`; do not assume a win. The current budget already adapts to frame
rate, so compare against it.

## Traps

* **Licensing.** Sodium's Polyform Shield and Voxy's All Rights Reserved terms do not allow copying their
  code into this repository. These notes and independent implementations are fine.
* **Draw calls.** A thousand small draws will be slower than the current single mesh. Merge first, then
  add detail.
* **Memory.** Voxy can keep 4 GiB of GPU geometry; a browser tab cannot. Cap the cache and evict by
  distance.
* **Threads.** Eagler's workers are opt-in and do not share the main heap. A worker design that assumes
  shared arrays will not port.
* **Shaders.** WebGL2 has no compute, no 64-bit integer type and no indirect count draw. Anything that
  depends on those must be rewritten for the CPU or dropped.
* **Version drift.** These notes describe 0.9.4+mc26.2 and 0.2.19-beta. Check the classes again before
  relying on a detail for a later version.

## Where to look

Sodium:

* `net/caffeinemc/mods/sodium/client/render/chunk/RenderSectionManager.java`
* `net/caffeinemc/mods/sodium/client/render/chunk/DefaultChunkRenderer.java`
* `net/caffeinemc/mods/sodium/client/render/chunk/region/RenderRegion.java`
* `net/caffeinemc/mods/sodium/client/render/chunk/vertex/format/impl/CompactChunkVertex.java`
* `net/caffeinemc/mods/sodium/client/render/chunk/occlusion/OcclusionCuller.java`
* `net/caffeinemc/mods/sodium/client/render/chunk/compile/executor/ChunkBuilder.java`
* `net/caffeinemc/mods/sodium/client/gpu/arena/**`
* `net/caffeinemc/mods/sodium/client/gui/SodiumOptions.java`

Voxy:

* `me/cortex/voxy/common/world/WorldEngine.java`
* `me/cortex/voxy/common/world/WorldSection.java`
* `me/cortex/voxy/common/voxelization/VoxelizedSection.java`
* `me/cortex/voxy/common/voxelization/WorldVoxilizedSectionMipper.java`
* `me/cortex/voxy/common/world/service/VoxelIngestService.java`
* `me/cortex/voxy/common/config/section/SectionSerializationStorage.java`
* `me/cortex/voxy/client/core/rendering/hierachical/AsyncNodeManager.java`
* `me/cortex/voxy/client/core/rendering/hierachical/HierarchicalOcclusionTraverser.java`
* `me/cortex/voxy/client/core/rendering/section/backend/mdic/MDICSectionRenderer.java`
* `me/cortex/voxy/client/config/VoxyConfig.java`
* `assets/voxy/shaders/lod/**`

## Links

* Sodium: <https://github.com/CaffeineMC/sodium>, <https://modrinth.com/mod/sodium>
* Voxy: <https://github.com/MCRcortex/voxy>, <https://modrinth.com/mod/voxy>
