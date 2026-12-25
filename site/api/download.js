// /download and /download/<abi>: sends the phone to the newest APK.
import { ABIS, fileName, fileUrl, findLatest } from "../lib/release.js";

export async function GET(request) {
  const abi = new URL(request.url).searchParams.get("abi") ?? ABIS[0];
  if (!ABIS.includes(abi)) return new Response("Unknown file", { status: 404 });

  const release = await findLatest();
  if (!release) {
    return new Response(null, {
      status: 302,
      headers: { Location: "/unavailable", "Cache-Control": "no-store" },
    });
  }
  return new Response(null, {
    status: 302,
    headers: {
      Location: fileUrl(release, fileName(release.version, abi)),
      "Cache-Control": "public, max-age=0, s-maxage=300",
    },
  });
}
