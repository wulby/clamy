#!/bin/zsh
# Double-click this file to start the local Clamy site server and open it in your browser.
# Keep the Terminal window open while previewing; close it (or press Ctrl+C) to stop the server.
cd "$(dirname "$0")"
(open "http://127.0.0.1:8791/website/" >/dev/null 2>&1 &)
echo "Clamy site running at http://127.0.0.1:8791/website/  (Ctrl+C to stop)"
python3 -m http.server 8791 --bind 127.0.0.1
