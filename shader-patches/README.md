# Shader patches

`src/main/resources/shaders/` holds the shader packs shipped with Radiance and is not versioned here (see `.gitignore`).
RadiatorLight changes to `shaders/world/ray_tracing/advanced.zip` are kept in `advanced-radiatorlight.patch`
(against the Radiance 0.1.6 pack). Apply inside the extracted zip with `patch -p1`, then re-zip.

- 0.1.10: thin glass (`ADV_THIN_GLASS`, default 1): glass keeps Fresnel reflection and tint, no ray bending, no TIR.
- 0.1.11: world render stage overlay writes depth like the text pass, samples intensity text, and has additive
  variants (`/world_overlay/additive`, `/world_overlay/additive_through`).
