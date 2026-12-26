# AR dice asset

Place the final model at:

`app/src/main/assets/ar/dice/dice.glb`

Runtime asset path constant should be:
`ar/dice/dice.glb`

## Model requirements

- Format: binary glTF 2.0 (`.glb`), not `.gltf` plus external files.
- One standard six-sided die, with values 1–6.
- Opposite faces must sum to seven (1–6, 2–5, 3–4).
- Origin at the geometric center of the die.
- Local axes: +X right, +Y up, +Z toward the viewer in the model's authored orientation.
- Dimensions: 24 mm edge length (0.024 m) at scale 1.0.
- Apply object transforms before export; scale should be (1,1,1).
- Rounded edges are welcome, but keep the silhouette close to a cube so face-up detection remains reliable.
- Pips must be actual geometry or part of the material texture, with strong contrast.
- Use PBR materials; embed all textures inside the GLB.
- Keep polygon count modest (target below 5,000 triangles).
- No animation, armature, cameras, or lights required.

The physics simulation is independent of scene objects and collides only with a mathematical plane. The renderer must use the die's final quaternion to determine which face points along the board's outward normal. The GLB's face numbering/orientation must match the six-face mapping documented in DicePhysics.kt; if the authored model uses another face layout, update that mapping when integrating the asset.

Until the GLB is supplied, a temporary procedural placeholder may be rendered. Do not add a fake GLB or commit an empty asset file.
