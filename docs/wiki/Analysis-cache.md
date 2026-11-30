# Analysis cache

Class files are analysed once and the result is cached in `build/testimpact/class-cache` under the build's settings directory, keyed by the content of each class file. A cache written by another plugin version, or a damaged file, is rebuilt without a warning. A cache file unused for 7 days is deleted. To clear the cache, delete that directory; a `clean` task of the root project does not necessarily remove it.

An unchanged class file is not even read. Next to the content key the cache records what the file system reports for each file (size, modification and change time, device and inode; for a jar entry the jar's own stat plus the entry size and CRC), and a later scan that finds exactly the same values uses the recorded result. Any difference means the file is read and hashed as before, so the result never differs from a scan without the cache.

A stat is recorded only for a file last modified or changed more than 3 seconds before the scan started, which covers coarse timestamp granularity (FAT keeps 2 seconds) and files being written while the scan runs. A file system that reports no change time is trusted only when the modification time has a sub-second part, so a whole-second timestamp is always read again. Entry names that occur twice in one jar are always read.

Residual risks: where the platform has no change time (for example Windows), a tool that rewrites a file with different content of the same size and then restores the old modification time to the exact sub-second value is not noticed; the same holds on a remote file system whose clock runs more than 3 seconds behind the build machine, and on a network file system whose client caches attributes (NFS `actimeo`) a file edited from another client may still show its old stat for that time. To rule this out, clear the cache directory.

The first build after this format change (cache format 2) ignores the old files and fills the cache once more.
