import axios from "axios";
export const api = axios.create({
  baseURL: "/api",
  withCredentials: true,
  timeout: 20000,
});
export const errorMessage = (e) =>
  e.response?.data?.errors?.join("; ") ||
  e.response?.data?.message ||
  (e.response
    ? "The request could not be completed. Please try again."
    : "Unable to reach GapMap. The server may be waking up. Please try again; your session has been kept.");
// Quiz drafts live in sessionStorage; never leave one behind for the next person on this device.
export function clearDrafts() {
  try {
    for (const key of Object.keys(sessionStorage))
      if (key.startsWith("gapmap-")) sessionStorage.removeItem(key);
  } catch {}
}
