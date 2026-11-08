// MegaMek spectator client - Vite configuration. GPLv3, part of MegaMek.
import { defineConfig } from "vitest/config";

export default defineConfig({
  // Relative asset URLs so the built files work wherever the gateway mounts them.
  base: "./",
  server: {
    port: 5173,
    // The dev client connects straight to ws://localhost:8080/ws (see src/net.ts); /state and /health are proxied
    // so curl-style checks work from the dev origin too.
    proxy: {
      "/state": "http://localhost:8080",
      "/health": "http://localhost:8080",
    },
  },
  build: {
    outDir: "dist",
    emptyOutDir: true,
    target: "es2022",
    sourcemap: true,
  },
  test: {
    environment: "node",
    include: ["test/**/*.test.ts"],
  },
});
