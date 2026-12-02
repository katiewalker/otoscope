set -e
export GIT_AUTHOR_NAME=t GIT_AUTHOR_EMAIL=t@t GIT_COMMITTER_NAME=t GIT_COMMITTER_EMAIL=t@t
git init -q -b main src && cd src
printf 'line1\nline2\nline3\n' > shared.txt; printf 'a\n' > mainonly.txt; git add .; git commit -qm init
git checkout -qb feature
printf 'line1\nline2 changed by branch\nline3\n' > shared.txt; git commit -qam "branch: edit shared"
printf 'new\n' > feature.txt; git add .; git commit -qm "branch: add feature.txt"
git checkout -q main; printf 'a\nb from master\n' > mainonly.txt; git commit -qam "master: edit mainonly"
git checkout -q feature; git merge -q --no-edit main
printf 'new\nmore\n' > feature.txt; git commit -qam "branch: after merge"
git checkout -q main; printf 'a\nb from master\nc later master\n' > mainonly.txt; git commit -qam "master: later"
git update-ref refs/pull/1/head feature
git config uploadpack.allowFilter true; git config uploadpack.allowAnySHA1InWant true
