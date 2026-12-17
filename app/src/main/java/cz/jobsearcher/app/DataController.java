package cz.jobsearcher.app;

import cz.jobsearcher.store.BundleException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/data")
public class DataController {
  private final DataService service;
  private final long maxRequestBytes;

  public DataController(DataService service, AppProperties props) {
    this.service = service;
    this.maxRequestBytes = props.upload().maxRequestBytes();
  }

  @GetMapping("/summary")
  public Map<String, Object> summary() {
    return Map.of("tables", service.summary());
  }

  /** Body: the zip bundle ({@code application/zip}). 422 when verification finds a mismatch. */
  @PostMapping(
      value = "/upload",
      consumes = {"application/zip", "application/octet-stream"})
  public ResponseEntity<DataService.UploadResult> upload(HttpServletRequest request)
      throws IOException {
    long declared = request.getContentLengthLong();
    if (declared > maxRequestBytes) {
      throw new BundleException(
          BundleException.Reason.TOO_LARGE, "request larger than " + maxRequestBytes + " bytes");
    }
    var result = service.upload(new Capped(request.getInputStream(), maxRequestBytes));
    return ResponseEntity.status(result.ok() ? HttpStatus.OK : HttpStatus.UNPROCESSABLE_CONTENT)
        .body(result);
  }

  @GetMapping("/download")
  public void download(HttpServletResponse response) throws IOException {
    response.setContentType(MediaType.parseMediaType("application/zip").toString());
    response.setHeader("Content-Disposition", "attachment; filename=\"job-searcher-data.zip\"");
    service.download(response.getOutputStream());
    response.flushBuffer();
  }

  /** Fails with TOO_LARGE once more than {@code max} bytes were read (chunked bodies too). */
  private static final class Capped extends FilterInputStream {
    private final long max;
    private long read;

    Capped(InputStream in, long max) {
      super(in);
      this.max = max;
    }

    private void count(long n) {
      if (n > 0 && (read += n) > max) {
        throw new BundleException(
            BundleException.Reason.TOO_LARGE, "request larger than " + max + " bytes");
      }
    }

    @Override
    public int read() throws IOException {
      int b = super.read();
      count(b < 0 ? 0 : 1);
      return b;
    }

    @Override
    public int read(byte[] b, int off, int len) throws IOException {
      int n = super.read(b, off, len);
      count(n);
      return n;
    }
  }
}
