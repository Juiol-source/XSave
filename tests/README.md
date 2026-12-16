# Host-side tests

These small tests exercise pure-Java parts of the project and do not need an
Android device or emulator.

```bash
# GIF encoder + median-cut palette
javac -d /tmp/xsave-test java/com/xsave/app/GifEncoder.java \
      java/com/xsave/app/ColorQuantizer.java tests/GifTest.java
java -cp /tmp/xsave-test GifTest /tmp/test.gif

# MP4 time-box parser (pass one or more local MP4 files)
javac -d /tmp/xsave-test java/com/xsave/app/Mp4Duration.java tests/Mp4Test.java
java -cp /tmp/xsave-test com.xsave.app.Mp4Test sample.mp4
```
