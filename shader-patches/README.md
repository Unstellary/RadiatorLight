# Shader patches

`src/main/resources/shaders/` holds the shader packs shipped with Radiance and is not versioned here (see `.gitignore`).
RadiatorLight changes to them are kept as patches against the Radiance 0.1.6 packs:

- `advanced-thin-glass.patch` (0.1.10): thin glass in `shaders/world/ray_tracing/advanced.zip`. Glass interfaces keep
  Fresnel reflection and tint but do not bend rays and have no total internal reflection (`ADV_THIN_GLASS`, default 1).
  Apply inside the extracted zip with `patch -p1`, then re-zip with the same entry order.
