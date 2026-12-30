// SmartFamily 3.2: connects a child's tablet without an email or a password.
// A parent creates a one-time code (valid for 10 minutes) for the child's profile; the tablet sends it here and
// receives a session of an account that belongs only to that profile. The code is checked, used up and rate-limited
// in the database (redeem_device_code). No message is ever sent to the account's internal address.
import { createClient } from "jsr:@supabase/supabase-js@2";

const URL_ = Deno.env.get("SUPABASE_URL")!;
const admin = createClient(URL_, Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!, { auth: { persistSession: false, autoRefreshToken: false } });
const DOMAIN = "@child.smartfamily.invalid";
const fail = (error: string, status = 400) => Response.json({ error }, { status });

Deno.serve(async (req) => {
  if (req.method !== "POST") return fail("method", 405);
  let code = "";
  try { code = String((await req.json()).code ?? ""); } catch { /* empty */ }
  if (code.length < 6 || code.length > 20) return fail("not_found");
  const ip = (req.headers.get("x-forwarded-for") ?? "").split(",")[0].trim();
  const { data: d, error } = await admin.rpc("redeem_device_code", { p_code: code, p_ip: ip });
  if (error || !d) return fail("server", 500);
  if (d.error) return fail(d.error);

  const email = d.uid + DOMAIN;
  const { data: found } = await admin.auth.admin.getUserById(d.uid);
  if (!found?.user) {
    const { error: e } = await admin.auth.admin.createUser({ id: d.uid, email, email_confirm: true, app_metadata: { child_device: true } });
    if (e) { console.error("create", e.message); return fail("server", 500); }
  } else if (found.user.email !== email) return fail("has_account");

  const { data: linked, error: le } = await admin.rpc("link_child_account", { p_member: d.member_id });
  if (le || linked !== true) { console.error("link", le?.message); return fail("server", 500); }

  const { data: g, error: ge } = await admin.auth.admin.generateLink({ type: "magiclink", email });
  if (ge || !g?.properties?.hashed_token) { console.error("token", ge?.message); return fail("server", 500); }
  const once = createClient(URL_, Deno.env.get("SUPABASE_ANON_KEY")!, { auth: { persistSession: false, autoRefreshToken: false } });
  const { data: v, error: ve } = await once.auth.verifyOtp({ type: "magiclink", token_hash: g.properties.hashed_token });
  if (ve || !v.session) { console.error("session", ve?.message); return fail("server", 500); }
  const s = v.session;
  return Response.json({
    session: { access_token: s.access_token, refresh_token: s.refresh_token, expires_in: s.expires_in, user: { id: s.user.id } },
    family_id: d.family_id, member_id: d.member_id, name: d.name,
  });
});
