# Bundled dependencies

`xsave-deps.jar` is a repackaged collection of classes from the following
Maven artifacts. `META-INF`, `module-info.class` and multi-release duplicates
were stripped. Keeping the dependency classes in one jar lets `build.sh` run
with only the Android SDK and JDK (no Gradle/Maven resolution required).

| Artifact | Version | License |
| --- | --- | --- |
| `androidx.media3:media3-extractor` | 1.11.0 | Apache-2.0 |
| `androidx.media3:media3-common` | 1.11.0 | Apache-2.0 |
| `androidx.media3:media3-container` | 1.11.0 | Apache-2.0 |
| `androidx.media3:media3-decoder` | 1.11.0 | Apache-2.0 |
| `com.google.guava:guava` | 33.3.1-android | Apache-2.0 |
| `androidx.annotation:annotation-jvm` | 1.6.0 | Apache-2.0 |
| `com.google.guava:failureaccess` | 1.0.2 | Apache-2.0 |

These classes are used by `Mp4Remuxer.java` (Media3's `Mp4Extractor` and
`MediaFormatUtil`, plus Guava collections used by Media3). See
`../THIRD_PARTY_NOTICES.md` and `../licenses/Apache-2.0.txt`.
