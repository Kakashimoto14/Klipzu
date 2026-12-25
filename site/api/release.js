// /api/release: version, sizes and checksums shown on the page.
import { describeFiles, findLatest } from "../lib/release.js";

export async function GET() {
  const release = await findLatest();
  if (!release) {
    return Response.json({ error: "unavailable" }, { status: 503, headers: { "Cache-Control": "no-store" } });
  }
  return Response.json(
    { version: release.version, files: await describeFiles(release) },
    { headers: { "Cache-Control": "public, max-age=0, s-maxage=300, stale-while-revalidate=86400" } },
  );
}
