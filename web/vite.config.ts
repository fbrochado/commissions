import react from "@vitejs/plugin-react";
import { defineConfig } from "vite";

const api = process.env.API_URL ?? "http://localhost:4200";

export default defineConfig({
  plugins: [react()],
  server: {
    proxy: {
      "/graphql": api,
      // Only the file route: /reports itself is a page of this app.
      "^/reports/.+/file$": api,
    },
  },
});
