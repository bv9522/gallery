# Android MCP local trust configuration

Script 02 reads the pinned GitHub CLI APT keyring digest from
`config/github-cli-archive-keyring.sha256`. Keep that digest under review;
the script verifies the downloaded keyring against it before installing it.

On the first Script 02 run, the policy template in this directory is copied
to the Ubuntu PRoot environment at:

`/root/.config/android-mcp/trust-policy.json`

That active file is device-local, is not inside the Gallery checkout, and is
never overwritten by later Script 02 runs. Edit the local copy when explicitly
trusting another repository or workflow.

The policy is keyed by exact canonical repository name and exact workflow path.
For every APK, Script 04 requires:
- an exact repository entry and workflow entry;
- one unambiguous variant path segment in the downloaded artifact path;
- a valid APK signature whose every reported signer fingerprint is allowed
  for that variant; and
- the configured Android package ID.

Repositories and workflows not listed are blocked from copying APKs to Android
Downloads. Their downloaded artifacts remain in Ubuntu for inspection. To
trust another workflow, add its exact path under that repository's `workflows`
object and define its package ID and variant path segments/fingerprints.

Debug and Release fingerprints are separate policy fields even when both builds
currently use the same update-compatible certificate. Do not add a fingerprint
until it has been independently verified from a trusted APK.
