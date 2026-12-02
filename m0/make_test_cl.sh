#!/bin/bash
set -euo pipefail
gen(){ for i in $(seq 1 $2); do echo "    val line$i = \"$1 $i\""; done; }
git checkout -q -f main
git branch -q -D test/m0-base test/m0-cl1 2>/dev/null || true
git checkout -q -b test/m0-base
mkdir -p src docs
{ echo "object A {"; gen A 40; echo "}"; } > src/A.kt
{ echo "object B {"; gen B 20; echo "}"; } > src/B.kt
printf '# Notes\n\nFirst note.\n' > docs/notes.md
printf 'old file\n' > old.txt
git add -A; git commit -qm "M0 test base: initial files"
git checkout -q -b test/m0-cl1
sed -i 's/"A 5"/"A 5 changed on CL"/; s/"A 6"/"A 6 changed on CL"/; s/"A 7"/"A 7 changed on CL"/' src/A.kt
{ echo "object C {"; gen C 10; echo "}"; } > src/C.kt
git add -A; git commit -qm "CL: edit A.kt, add C.kt"
git mv src/B.kt src/Bee.kt; sed -i 's/object B /object Bee /' src/Bee.kt; git rm -q old.txt
git add -A; git commit -qm "CL: rename B.kt to Bee.kt, delete old.txt"
git checkout -q test/m0-base
sed -i 's/"A 30"/"A 30 changed on base"/' src/A.kt
printf '# Notes\n\nFirst note.\nSecond note from base.\n' > docs/notes.md
{ echo "object FromMaster {"; gen M 8; echo "}"; } > src/FromMaster.kt
git add -A; git commit -qm "Base: edit A.kt line 30, notes, add FromMaster.kt"
git checkout -q test/m0-cl1
git merge -q --no-edit -m "Merge test/m0-base into test/m0-cl1" test/m0-base
sed -i 's/"A 32"/"A 32 changed on CL after merge"/' src/A.kt
sed -i 's/"M 3"/"M 3 changed on CL"/' src/FromMaster.kt
git add -A; git commit -qm "CL: after merge, edit A.kt line 32 and FromMaster.kt"
git checkout -q test/m0-base
printf '# Notes\n\nFirst note.\nSecond note from base.\nThird note, later base.\n' > docs/notes.md
git add -A; git commit -qm "Base: later note (not merged into CL)"
git status --short
git log --oneline --graph test/m0-base test/m0-cl1 | cat
