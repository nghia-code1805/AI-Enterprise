import { HttpClient, HttpContext, HttpHeaders, HttpParams, HttpResponse } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';
import { map, Observable, throwError } from 'rxjs';
import { API_BASE_URL } from './api-base-url';
import { ApiError, ErrorCodes } from './api-error';

/** Hình dạng chung của kiểu `XxxData` do generator sinh cho mỗi thao tác. */
export interface OperationData {
  url: string;
  path?: object;
  query?: object;
  body?: unknown;
}

/** Thân phản hồi thành công: hợp các giá trị của `XxxResponses` (generator chỉ đưa mã 2xx vào đó). */
export type SuccessBody<TResponses> = TResponses[keyof TResponses];

export interface ApiOptions {
  /** Dành cho interceptor (khóa `Idempotency-Key`, `SKIP_RETRY`…); đi qua nguyên vẹn tới `HttpClient`. */
  context?: HttpContext;
  /** Giá trị `If-Match` nguyên văn, thường là `ETag` của lần đọc trước (kể cả dấu nháy: `"3"`). */
  ifMatch?: string;
  /** Kiểu của thân thô; thân JSON thì bỏ trống. */
  contentType?: string;
}

/**
 * Đọc `ETag` của một phản hồi thành công, nguyên dạng (kể cả dấu nháy). Thiếu hay rỗng thì ném `ApiError`
 * `MEP-WEB-UNEXPECTED` (lõi luôn đặt `ETag` cho tài nguyên có `version`): một `If-Match` rỗng sau này chỉ ra 400 khó hiểu.
 */
export function readETag(headers: HttpHeaders, status: number, url: string): string {
  const etag = headers.get('ETag');
  if (etag === null || etag.trim() === '') {
    throw new ApiError({
      status,
      code: ErrorCodes.UNEXPECTED,
      title: 'Lỗi ngoài dự kiến',
      detail: `Hệ thống phản hồi thiếu thông tin phiên bản (ETag) của ${url}. Thử lại sau hoặc báo bộ phận hỗ trợ.`,
    });
  }
  return etag;
}

/** Phản hồi của một lần ghi: thân, `ETag` nguyên dạng và mã HTTP (lõi phân biệt `200` có hiệu lực ngay với `202` chờ duyệt). */
export interface WriteResult<T> {
  body: T;
  etag: string;
  status: number;
}

/** Tệp tải về: nội dung và tên lõi đặt ở `Content-Disposition` (`null` khi không có). */
export interface DownloadedFile {
  blob: Blob;
  fileName: string | null;
}

type Method = 'GET' | 'POST' | 'PUT' | 'PATCH' | 'DELETE';

/**
 * Lớp mỏng trên `HttpClient` cho kiểu sinh từ `docs/api/openapi.json`: ghép URL, thay `{tham-số}` đường dẫn,
 * dựng query, đặt `If-Match`. Không thêm `Authorization` hay `Idempotency-Key` (việc của interceptor và chỗ gọi).
 *
 * Cách dùng: `client.get<MeData, MeResponses>({ url: '/api/me' })` với `MeData`/`MeResponses` từ `./generated`.
 */
@Injectable({ providedIn: 'root' })
export class ApiClient {
  private readonly http = inject(HttpClient);
  private readonly baseUrl = inject(API_BASE_URL).replace(/\/+$/, '');

  get<TData extends OperationData, TResponses>(
    data: Omit<TData, 'body'>,
    options?: ApiOptions,
  ): Observable<SuccessBody<TResponses>> {
    return this.request<SuccessBody<TResponses>>('GET', data, undefined, options);
  }

  /** Như `get` nhưng trả thêm `ETag` nguyên dạng (`"3"`) để gửi lại ở `If-Match`; thiếu `ETag` là lỗi. */
  getWithETag<TData extends OperationData, TResponses>(
    data: Omit<TData, 'body'>,
    options?: ApiOptions,
  ): Observable<{ body: SuccessBody<TResponses>; etag: string }> {
    return this.requestResponse<SuccessBody<TResponses>>('GET', data, undefined, options).pipe(
      map((response) => ({
        body: response.body as SuccessBody<TResponses>,
        etag: readETag(response.headers, response.status, data.url),
      })),
    );
  }

  post<TData extends OperationData, TResponses>(
    data: TData,
    options?: ApiOptions,
  ): Observable<SuccessBody<TResponses>> {
    return this.request<SuccessBody<TResponses>>('POST', data, data.body, options);
  }

  put<TData extends OperationData, TResponses>(data: TData, options?: ApiOptions): Observable<SuccessBody<TResponses>> {
    return this.request<SuccessBody<TResponses>>('PUT', data, data.body, options);
  }

  /**
   * `POST` nội dung thô của một tệp (lõi không nhận `multipart`). `contentType` luôn nói rõ: kiểu trình duyệt tự đoán theo máy, tệp
   * CSV trên máy có Excel thường mang `application/vnd.ms-excel`.
   */
  upload<TData extends OperationData, TResponses>(
    data: Omit<TData, 'body'>,
    content: ArrayBuffer,
    contentType: string,
    options?: Pick<ApiOptions, 'context'>,
  ): Observable<SuccessBody<TResponses>> {
    return this.request<SuccessBody<TResponses>>('POST', data, content, { ...options, contentType });
  }

  /** Như `post` nhưng trả thêm `ETag` và mã HTTP; thiếu `ETag` là lỗi. */
  postWithETag<TData extends OperationData, TResponses>(
    data: TData,
    options?: ApiOptions,
  ): Observable<WriteResult<SuccessBody<TResponses>>> {
    return this.write<SuccessBody<TResponses>>('POST', data, options);
  }

  /** Như `put` nhưng trả thêm `ETag` và mã HTTP; thiếu `ETag` là lỗi. */
  putWithETag<TData extends OperationData, TResponses>(
    data: TData,
    options?: ApiOptions,
  ): Observable<WriteResult<SuccessBody<TResponses>>> {
    return this.write<SuccessBody<TResponses>>('PUT', data, options);
  }

  /**
   * Tải một tệp (`GET`). Nhận `ArrayBuffer` chứ không `Blob`: thân của phản hồi lỗi là `problem+json`, và chỉ `ArrayBuffer` đọc lại
   * được ngay để ra đúng mã lỗi (`toApiError`).
   */
  download<TData extends OperationData>(data: Omit<TData, 'body'>): Observable<DownloadedFile> {
    let url: string;
    try {
      url = this.baseUrl + expandPath(data.url, data.path);
    } catch (error) {
      return throwError(() => error);
    }
    return this.http.get(url, { params: toParams(data.query), observe: 'response', responseType: 'arraybuffer' }).pipe(
      map((response) => ({
        blob: new Blob([response.body ?? new ArrayBuffer(0)], {
          type: response.headers.get('Content-Type') ?? 'application/octet-stream',
        }),
        fileName: fileNameOf(response.headers.get('Content-Disposition')),
      })),
    );
  }

  patch<TData extends OperationData, TResponses>(
    data: TData,
    options?: ApiOptions,
  ): Observable<SuccessBody<TResponses>> {
    return this.request<SuccessBody<TResponses>>('PATCH', data, data.body, options);
  }

  delete<TData extends OperationData, TResponses>(
    data: Omit<TData, 'body'>,
    options?: ApiOptions,
  ): Observable<SuccessBody<TResponses>> {
    return this.request<SuccessBody<TResponses>>('DELETE', data, undefined, options);
  }

  private write<T>(method: Method, data: OperationData, options?: ApiOptions): Observable<WriteResult<T>> {
    return this.requestResponse<T>(method, data, data.body, options).pipe(
      map((response) => ({
        body: response.body as T,
        etag: readETag(response.headers, response.status, data.url),
        status: response.status,
      })),
    );
  }

  private request<T>(
    method: Method,
    data: Omit<OperationData, 'body'>,
    body: unknown,
    options?: ApiOptions,
  ): Observable<T> {
    return this.requestResponse<T>(method, data, body, options).pipe(map((response) => response.body as T));
  }

  private requestResponse<T>(
    method: Method,
    data: Omit<OperationData, 'body'>,
    body: unknown,
    options?: ApiOptions,
  ): Observable<HttpResponse<T>> {
    let url: string;
    try {
      url = this.baseUrl + expandPath(data.url, data.path);
    } catch (error) {
      return throwError(() => error);
    }
    const headers = {
      ...(options?.ifMatch === undefined ? {} : { 'If-Match': options.ifMatch }),
      ...(options?.contentType === undefined ? {} : { 'Content-Type': options.contentType }),
    };
    return this.http.request<T>(method, url, {
      body,
      params: toParams(data.query),
      headers,
      context: options?.context,
      observe: 'response',
      responseType: 'json',
    });
  }
}

/** Tên tệp trong `Content-Disposition`: ưu tiên `filename*` (RFC 5987), bỏ mọi phần đường dẫn; sai dạng thì `null`. */
export function fileNameOf(disposition: string | null): string | null {
  if (disposition === null) {
    return null;
  }
  const encoded = /filename\*\s*=\s*UTF-8''([^;]+)/i.exec(disposition)?.[1];
  const plain = /filename\s*=\s*(?:"([^"]*)"|([^;]+))/i.exec(disposition);
  let name = plain?.[1] ?? plain?.[2];
  if (encoded !== undefined) {
    try {
      name = decodeURIComponent(encoded.trim());
    } catch {
      // Mã hóa hỏng: dùng `filename` thường.
    }
  }
  const base = name?.trim().split(/[\\/]/).pop() ?? '';
  return base === '' ? null : base;
}

/** Thay `{tên}` bằng giá trị đã `encodeURIComponent`; thiếu, rỗng, `.` hoặc `..` là lỗi (không gửi request). */
function expandPath(template: string, path: object | undefined): string {
  const values = (path ?? {}) as Record<string, unknown>;
  return template.replace(/\{([^}]+)\}/g, (_placeholder, name: string) => {
    const value = values[name];
    const text = value === undefined || value === null ? '' : String(value);
    // `.` và `..` không bị `encodeURIComponent` đổi nên sẽ thành đoạn đi lên thư mục (`/api/things/..`).
    if (text === '' || text === '.' || text === '..') {
      throw new Error(`Thiếu hoặc sai tham số đường dẫn {${name}} cho ${template}.`);
    }
    return encodeURIComponent(text);
  });
}

/** Query: bỏ giá trị `undefined`/`null`, mảng thành nhiều tham số cùng tên, mọi giá trị ra chuỗi (không ép số). */
function toParams(query: object | undefined): HttpParams {
  let params = new HttpParams();
  for (const [key, raw] of Object.entries(query ?? {})) {
    const values: unknown[] = Array.isArray(raw) ? raw : [raw];
    for (const value of values) {
      if (value !== undefined && value !== null) {
        params = params.append(key, String(value));
      }
    }
  }
  return params;
}
