# Mascot Overlay
Push to GitHub, open Actions > Build APK, download the artifact, unzip and install.

Convert a transparent VP9 WebM (colour left, alpha right):

    ffmpeg -c:v libvpx-vp9 -i in.webm -filter_complex "[0:v]scale=540:-2,format=yuva420p,split[c][m];[m]alphaextract,format=yuv420p[a];[c]format=yuv420p[rgb];[rgb][a]hstack" -c:v libx264 -crf 20 -pix_fmt yuv420p -movflags +faststart -an out.mp4

Each CI debug build has a new signing key, so uninstall the old app before installing a new one (imported clips are removed).
