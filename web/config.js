// Where the backend lives. This is the ONLY place the address is set (it is not read from the page address on purpose:
// a link that could change it would let someone send your sign-in to a server of their own).
// The security headers in vercel.json allow requests to this origin only.
export const config = {
  apiBase: "https://stressguard-api.vercel.app/api/v1",
  healthUrl: "https://stressguard-api.vercel.app/actuator/health",
  repoUrl: "https://github.com/Ankitpal9099/stressguard-ai-enterprise",
  docsUrl: "https://stressguard-api.vercel.app/swagger-ui.html",
};
