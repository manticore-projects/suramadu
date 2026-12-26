import htmlTemplate from './templates/upload.html'
import { ModuleDef } from './suramadu-inject'
import { isIOS, markNavigatingAway } from "./suramadu-util";
import { appFrameProtoOut } from './proto/proto.out';
import { commonProto } from "./proto/proto.common";

export const filesInjectable = {
    cfg: 'webswing.config' as const,
    instanceId: 'socket.instanceId' as const,
    send: 'socket.send' as const,
    sendSimpleEvent: 'socket.sendSimpleEvent' as const,
    translate: 'translate.translate' as const,
    getFocusedWindow: 'base.getFocusedWindow' as const,
    focusDefault: 'focusManager.focusDefault' as const
}

export interface IFilesService {
    'files.process': (event: appFrameProtoOut.IFileDialogEventMsgOutProto) => void,
    'files.close': () => void,
    'files.download': (url: string) => void,
    'files.link': (url: string) => void,
    'files.print': (url: string) => void,
    'files.redirect': (url: string) => void
}

const FileEventType = appFrameProtoOut.FileDialogEventMsgOutProto.FileDialogEventTypeProto;
const SimpleEventType = commonProto.SimpleEventMsgInProto.SimpleEventTypeProto
interface IActiveFileDialogHolder {
    win: Window;
    autoUpload: (data: appFrameProtoOut.IFileDialogEventMsgOutProto, instanceId?: string) => void;
    autoSave: (data: appFrameProtoOut.IFileDialogEventMsgOutProto, instanceId?: string) => void;
    open: (data: appFrameProtoOut.IFileDialogEventMsgOutProto, instanceId?: string) => void;
    close: () => void;
    download: (url: string) => void, link: (url: string) => void, print: (url: string) => void
}
interface IDownloadDialogData {
    title: string;
    message: string;
    buttonMessage: string;
}

/** One in-flight upload request. The server protocol is one file per request. */
interface IActiveUpload {
    xhr: XMLHttpRequest;
    /** original (client-side) file name - key for the uploadingFiles bookkeeping */
    name: string;
    loaded: number;
    total: number;
}

/** Response of the 'file' upload endpoint. */
interface IUploadResponse {
    files: { name: string; id: string }[];
}

/**
 * File types the browser can show by itself. The type is taken from this list and never from the
 * server's answer: a blob: page has the origin of the application, so HTML, SVG or XML opened
 * this way would run its scripts inside the session.
 */
const VIEWABLE_TYPES: { [extension: string]: string } = {
    pdf: 'application/pdf',
    png: 'image/png',
    jpg: 'image/jpeg',
    jpeg: 'image/jpeg',
    gif: 'image/gif',
    webp: 'image/webp',
    txt: 'text/plain;charset=utf-8',
    log: 'text/plain;charset=utf-8',
    csv: 'text/plain;charset=utf-8',
    sql: 'text/plain;charset=utf-8',
    json: 'text/plain;charset=utf-8'
};
const DOWNLOAD_MESSAGE_TIMEOUT = 15000;
/** The new tab reads the file from memory, so its URL has to outlive the message. */
const BLOB_URL_LIFETIME = 10 * 60 * 1000;

export class FilesModule extends ModuleDef<typeof filesInjectable, IFilesService> {
    private html?: string;
    private holderMap: { [K: string]: IActiveFileDialogHolder } = {};


    public ready = () => {
        this.html = this.api.translate(htmlTemplate);
    };

    public provides() {
        return {
            'files.process': this.process,
            'files.close': this.close,
            'files.download': this.download,
            'files.link': this.link,
            'files.print': this.print,
            'files.redirect': this.redirect
        }
    }

    private process(event: appFrameProtoOut.IFileDialogEventMsgOutProto) {
        if (event.eventType === FileEventType.AutoUpload) {
            this.autoUpload(event, this.api.instanceId());
        } else if (event.eventType === FileEventType.AutoSave) {
            this.autoSave(event, this.api.instanceId());
        } else if (event.eventType === FileEventType.Open) {
            this.open(event, this.api.instanceId());
        } else if (event.eventType === FileEventType.Close) {
            this.close();
        }
    }

    private getHolder() {
        const win = this.api.getFocusedWindow();

        // try cleanup
        for (const winName in this.holderMap) {
            if (!this.holderMap[winName].win || this.holderMap[winName].win.closed) {
                delete this.holderMap[winName];
            }
        }

        if (!this.holderMap[win.name]) {
            this.setup(win);
        }

        return this.holderMap[win.name];
    }

    private autoUpload(data: appFrameProtoOut.IFileDialogEventMsgOutProto, instanceId?: string) {
        this.getHolder().autoUpload(data, instanceId);
    }

    private autoSave(data: appFrameProtoOut.IFileDialogEventMsgOutProto, instanceId?: string) {
        this.getHolder().autoSave(data, instanceId);
    }

    private open(data: appFrameProtoOut.IFileDialogEventMsgOutProto, instanceId?: string) {
        this.getHolder().open(data, instanceId);
    }

    private close() {
        this.getHolder().close();
    }

    private download(url: string) {
        this.getHolder().download(url);
    }

    private link(url: string) {
        this.getHolder().link(url);
    }

    private print(url: string) {
        this.getHolder().print(url);
    }

    private redirect(url: string) {
        // our own navigation (e.g. post-shutdown redirect) - don't trigger the close warning
        markNavigatingAway();
        window.location.href = url;
    }

    private setup(win: Window) {
        const doc = $(win.document);
        const rootElement = (doc.find(".suramadu-element-content") as unknown) as JQuery<HTMLElement>;
        rootElement.append(this.html!);

        // Native XHR upload core. Replaced blueimp-file-upload (and with it
        // jquery.iframe-transport and the vendored jquery.ui.widget copy):
        // the server protocol stays unchanged - multipart POST to the 'file'
        // endpoint with fields 'instanceId' and 'files[]', one file per
        // request, JSON response { files: [ { name, id } ] }.
        let activeUploads: IActiveUpload[] = [];
        let uploadingFiles: string[] = [];
        let uploadedFiles: string[] = [];
        let timeout: number | undefined;
        let errorTimeout: number | undefined;
        let closeAfterErrorTimeout: boolean;
        // while the auto-upload dialog is active, a drop anywhere in the app uploads
        let autoDropActive = false;

        const uploadBar = rootElement.find('div[data-id="uploadBar"]');
        const fileDialogTransferBarClientId = uploadBar.find('input[data-id="fileDialogTransferBarClientId"]');

        const fileActionButtonGroup = uploadBar.find('div[data-id="fileActionButtonGroup"]');
        const deleteSelectedButton = uploadBar.find('button[data-id="deleteSelectedButton"]');
        const downloadSelectedButton = uploadBar.find('button[data-id="downloadSelectedButton"]');
        const uploadBtn = uploadBar.find('div[data-id="fileUploadBtn"]');

        const dropZone = uploadBar.find('div[data-id="fileDropArea"]');
        const cancelBtn = uploadBar.find('button[data-id="cancelBtn"]');
        const getFileInput = () => uploadBar.find('input[data-id="fileInput"]');

        const uploadProgressBar = rootElement.find('div[data-id="fileDialogTransferProgressBar"]');
        const uploadProgress = rootElement.find('div[data-id="progress"] .ws-progress-bar');
        const fileDialogErrorMessage = rootElement.find('div[data-id="fileDialogErrorMessage"]');
        const fileDialogErrorMessageContent = rootElement.find('div[data-id="fileDialogErrorMessageContent"]');
        const fileDialogSuccessMessage = rootElement.find('div[data-id="fileDialogSuccessMessage"]');
        const fileDialogSuccessMessageContent = rootElement.find('div[data-id="fileDialogSuccessMessageContent"]');

        const autoUploadBar = rootElement.find('div[data-id="autoUploadBar"]');
        const uploadAutoUploadButton = autoUploadBar.find('button[data-id="uploadAutoUploadButton"]');
        const cancelAutoUploadButton = autoUploadBar.find('button[data-id="cancelAutoUploadButton"]');
        const getAutoFileInput = () => autoUploadBar.find('input[data-id="autoFileInput"]');
        const autoUploadfileDialogTransferBarClientId = autoUploadBar.find('input[data-id="autoUploadfileDialogTransferBarClientId"]');

        const autoSaveBar = rootElement.find('div[data-id="autoSaveBar"]');
        const autoSaveInput = autoSaveBar.find('input[data-id="autoSaveInput"]');
        const autoSaveButton = autoSaveBar.find('button[data-id="autoSaveButton"]');
        const cancelAutoSaveButton = autoSaveBar.find('button[data-id="cancelAutoSaveButton"]');

        const linkDialog = rootElement.find('div[data-id="downloadLinkDialog"]');

        const downloadMessage = rootElement.find('div[data-id="downloadMessage"]');
        let downloadMessageTimeout: number | undefined;

        // hide all
        uploadProgressBar.hide();
        autoUploadBar.hide();
        autoUploadBar.detach();
        autoSaveBar.hide();
        autoSaveBar.detach();
        uploadBar.hide();
        uploadBar.detach();
        linkDialog.hide();
        linkDialog.detach();
        downloadMessage.hide();
        downloadMessage.detach();

        // Combined progress over all in-flight requests (blueimp's 'progressall')
        const renderProgress = () => {
            let loaded = 0;
            let total = 0;
            activeUploads.forEach((u) => {
                loaded += u.loaded;
                total += u.total;
            });
            const progress = total > 0 ? Math.floor(loaded / total * 100) : 0;
            const $jsProgressBar = rootElement.find(".ws-progress-bar");
            const $jsProgressText = rootElement.find(".ws-progress-text");
            $jsProgressBar.css('width', progress + '%');
            $jsProgressText.find("em").text(progress + "%");
        }

        const uploadFailed = (entry: IActiveUpload, message: string) => {
            setProgressBarVisible(false);
            // server/proxy response is untrusted - render as text, never as HTML
            const p = doc[0].createElement('p');
            p.textContent = message || '';
            fileDialogErrorMessageContent.append(p);
            if (!errorTimeout) {
                this.animateShow(fileDialogErrorMessage);
            } else {
                clearTimeout(errorTimeout);
            }
            const index = uploadingFiles.indexOf(entry.name);
            if (index >= 0) {
                uploadingFiles.splice(index, 1);
            }
            checkUploadingFinished();
            errorTimeout = setTimeout(() => {
                errorTimeout = undefined;
                fileDialogErrorMessageContent.html("");
                fileDialogErrorMessage.hide("fast");
                if (closeAfterErrorTimeout) {
                    close();
                }
            }, 3000);
        }

        const uploadDone = (entry: IActiveUpload, responseText: string) => {
            let result: Partial<IUploadResponse> | null;
            try {
                result = JSON.parse(responseText) as Partial<IUploadResponse> | null;
            } catch (e) {
                uploadFailed(entry, responseText);
                return;
            }
            const first = result?.files?.[0];
            if (first == null) {
                uploadFailed(entry, responseText);
                return;
            }
            const $jsProgressText = rootElement.find(".ws-progress-text");
            $jsProgressText.find("em").text(this.api.translate("files.progComplete"));
            const finishedFile = first.name;
            const fileId = first.id;

            this.api.send({
                upload: {
                    fileId
                }
            });

            uploadedFiles.push(finishedFile);
            const index = uploadingFiles.indexOf(entry.name);
            if (index >= 0) {
                uploadingFiles.splice(index, 1);
            }
            checkUploadingFinished();
        }

        const uploadFiles = (files: ArrayLike<File> | null, instanceId: string) => {
            if (files == null || files.length === 0) {
                return;
            }
            fileDialogSuccessMessageContent.html("");
            fileDialogSuccessMessage.hide("fast");
            setProgressBarVisible(true);

            Array.prototype.forEach.call(files, (file: File) => {
                const xhr = new XMLHttpRequest();
                const entry: IActiveUpload = { xhr, name: file.name, loaded: 0, total: Math.max(file.size, 1) };
                activeUploads.push(entry);
                uploadingFiles.push(file.name);

                const formData = new FormData();
                formData.append('instanceId', instanceId);
                formData.append('files[]', file, file.name);

                xhr.open('POST', this.getFileUrl('file'));
                xhr.withCredentials = true;
                xhr.upload.onprogress = (e: ProgressEvent) => {
                    if (e.lengthComputable) {
                        entry.loaded = e.loaded;
                        entry.total = e.total;
                        renderProgress();
                    }
                };
                xhr.onload = () => {
                    entry.loaded = entry.total;
                    renderProgress();
                    if (xhr.status >= 200 && xhr.status < 300) {
                        uploadDone(entry, xhr.responseText);
                    } else {
                        uploadFailed(entry, xhr.responseText);
                    }
                };
                xhr.onerror = () => {
                    uploadFailed(entry, xhr.responseText);
                };
                // onabort intentionally empty: cancelUpload drives the UI reset
                xhr.send(formData);
            });
        }

        const checkUploadingFinished = () => {
        	if (uploadingFiles.length === 0) {
        		if (uploadedFiles.length > 0) {
        			fileDialogSuccessMessageContent.html(this.api.translate('<p>${files.uploadComplete}</p>'));
        	        this.animateShow(fileDialogSuccessMessage);
        		}
        		this.filesSelected(uploadedFiles);
        		uploadedFiles = [];
        		setTimeout(() => {
        		   	setProgressBarVisible(false);
        		}, 5000);
                activeUploads = [];
            }
        }

        const cancelFileSelection = () => {
            this.sendMessageEvent(SimpleEventType.cancelFileSelection);
            cancelUpload();
        }

        const cancelUpload = () => {
            this.filesSelected([]);
            activeUploads.forEach((u) => {
                try {
                    u.xhr.abort();
                } catch (e) {
                    // already finished
                }
            });
            activeUploads = [];
            uploadingFiles = [];
            setProgressBarVisible(false);
        }

        // file pickers: clear the input after reading so picking the same
        // file again re-triggers 'change' (blueimp used to replace the input)
        uploadBar.on('change', 'input[data-id="fileInput"]', () => {
            const inputEl = getFileInput()[0] as HTMLInputElement;
            uploadFiles(inputEl.files, fileDialogTransferBarClientId.val() as string);
            inputEl.value = '';
        });

        autoUploadBar.on('change', 'input[data-id="autoFileInput"]', () => {
            const inputEl = getAutoFileInput()[0] as HTMLInputElement;
            uploadFiles(inputEl.files, autoUploadfileDialogTransferBarClientId.val() as string);
            inputEl.value = '';
        });

        // drag & drop
        const extractDroppedFiles = (e: { originalEvent?: Event }): FileList | null => {
            const oe = e.originalEvent as DragEvent | undefined;
            return oe?.dataTransfer?.files ?? null;
        }

        dropZone.bind('dragover', (e) => {
            // required so the browser allows the drop
            e.preventDefault();
        });

        dropZone.bind('drop', (e) => {
            e.preventDefault();
            e.stopPropagation();
            uploadFiles(extractDroppedFiles(e), fileDialogTransferBarClientId.val() as string);
        });

        rootElement.bind('drop', (e) => {
            // never let the browser navigate to a dropped file
            e.preventDefault();
            if (autoDropActive) {
                uploadFiles(extractDroppedFiles(e), autoUploadfileDialogTransferBarClientId.val() as string);
            }
        });

        cancelAutoSaveButton.bind('click', cancelFileSelection);
        cancelAutoUploadButton.bind('click', cancelFileSelection);
        cancelBtn.bind('click', cancelFileSelection);

        deleteSelectedButton.bind('click', () => {
            this.sendMessageEvent(SimpleEventType.deleteFile);
        });

        downloadSelectedButton.bind('click', () => {
            this.sendMessageEvent(SimpleEventType.downloadFile);
        });

        uploadAutoUploadButton.bind('click', () => {
            getAutoFileInput().click();
        });

        uploadBtn.bind('click', () => {
        	getFileInput().click();
        });

        autoSaveButton.bind('click', () => {
            const fileString = autoSaveInput.val() as string;
            if (validateFilename() && fileString.length > 0) {
                this.filesSelected([fileString]);
            }
        });

        const validateFilename = () => {
            const fileString = autoSaveInput.val() as string;
            if (fileString && fileString.match(/^[a-zA-Z0-9. _-]*$/)) {
                fileDialogErrorMessageContent.html("");
                fileDialogErrorMessage.hide("fast");
                return true;
            } else {
                fileDialogErrorMessageContent.html(this.api.translate('<p>${files.saveInvlidFilename}</p>'));
                this.animateShow(fileDialogErrorMessage);
                return false;
            }
        }

        autoSaveInput.bind('input', validateFilename);

        const setProgressBarVisible = (bool: boolean) => {
            if (bool) {
                uploadProgress.css('width', '0%');
                uploadProgressBar.fadeIn(200);
            } else {
                uploadProgressBar.fadeOut(200);
                uploadProgress.css('width', '0%');
            }
        }

        const displayDownloadLinkDialog = (msg: IDownloadDialogData, url: string) => {
            if (linkDialog.closest(rootElement).length === 0) {
                rootElement.append(linkDialog);
            }

            const title = linkDialog.find('div[data-id="title"]');
            title.html(this.api.translate(msg.title));

            const message = linkDialog.find('div[data-id="message"]');
            message.html(this.api.translate(msg.message));

            const linkBtn = linkDialog.find('button[data-id="downloadLinkButton"]');
            linkBtn.html(this.api.translate(msg.buttonMessage));
            linkBtn.off('click').on('click', () => {
                window.open(url, '_blank');
                closeDownloadLinkDialog(linkDialog, rootElement);
            }).blur();

            const closeBtn = linkDialog.find('button[data-id="cancelDownloadLinkButton"]');
            closeBtn.off('click').on('click', () => {
                closeDownloadLinkDialog(linkDialog, rootElement);
            }).blur();

            linkDialog.show();
            if ((doc as any).activeElement) {
                (doc as any).activeElement.blur();
            }
            linkBtn[0].focus();
        }

        rootElement.bind('dragover', (e) => {
            // required so the browser allows the drop anywhere in the app
            e.preventDefault();
            if (!timeout) {
                dropZone.addClass('ws-filebar-dropArea--ondrag');
            } else {
                clearTimeout(timeout);
            }

            timeout = setTimeout(() => {
                timeout = undefined;
                dropZone.removeClass('ws-filebar-dropArea--ondrag');
            }, 100);
        });

        const fhAutoUpload = (data: appFrameProtoOut.IFileDialogEventMsgOutProto, instanceId?: string) => {
            if (autoUploadBar.closest(rootElement).length === 0) {
                rootElement.append(autoUploadBar);
                setProgressBarVisible(false);
                fileDialogSuccessMessageContent.html("");
                fileDialogSuccessMessage.hide("fast");
            }
            uploadingFiles = [];
            uploadedFiles = [];
            autoUploadfileDialogTransferBarClientId.val(instanceId!);
            getAutoFileInput().prop("multiple", data.isMultiSelection);
            getAutoFileInput().attr("accept", data.filter!);
            // accept drag&drop anywhere in the app while the dialog is active
            // (reset in fhClose so a stray drop can't upload without a dialog)
            autoDropActive = true;
            this.animateShow(autoUploadBar);
            // open the native file picker right away if the user activation from the click
            // that opened the Swing dialog is still alive; otherwise the bar's browse
            // button remains as fallback
            const inputEl = getAutoFileInput()[0] as HTMLInputElement & { showPicker?: () => void };
            if (inputEl != null) {
                try {
                    if (typeof inputEl.showPicker === 'function') {
                        inputEl.showPicker();
                    } else {
                        inputEl.click();
                    }
                } catch (e) {
                    // no transient user activation - user clicks the browse button instead
                }
            }
        };

        const fhAautoSave = (data: appFrameProtoOut.IFileDialogEventMsgOutProto, _?: string) => {
            // if the application preset a valid file name, accept it without prompting -
            // the browser's own download UI allows renaming anyway
            const preset = data.selection;
            if (this.api.cfg.autoAcceptSaveName !== false && preset != null && preset.length > 0
                && /^[a-zA-Z0-9. _-]+$/.test(preset)) {
                this.filesSelected([preset]);
                return;
            }
            if (autoSaveBar.closest(rootElement).length === 0) {
                rootElement.append(autoSaveBar);
            }
            autoSaveInput.val(data.selection!);
            fileDialogSuccessMessageContent.html("");
            fileDialogSuccessMessage.hide("fast");
            this.animateShow(autoSaveBar);
        };

        const fhOpen = (data: appFrameProtoOut.IFileDialogEventMsgOutProto, instanceId?: string) => {
            closeAfterErrorTimeout = false;
            if (uploadBar.closest(rootElement).length === 0) {
                rootElement.append(uploadBar);
                setProgressBarVisible(false);
                fileDialogSuccessMessageContent.html("");
                fileDialogSuccessMessage.hide("fast");
            }
            fileDialogTransferBarClientId.val(instanceId!);

            appendOrDetach(downloadSelectedButton, fileActionButtonGroup, data.allowDownload!);
            appendOrDetach(uploadBtn, fileActionButtonGroup, data.allowUpload!);
            appendOrDetach(deleteSelectedButton, fileActionButtonGroup, data.allowDelete!);

            this.showOrHide(dropZone, data.allowUpload!);
            this.showOrHide(cancelBtn, (data.allowDownload! || data.allowUpload! || data.allowDelete!) && !data.customDialog);
            getFileInput().prop("multiple", data.isMultiSelection);
            getFileInput().attr("accept", data.filter!);

            this.showOrHide(uploadBar, data.allowDownload || data.allowUpload || data.allowDelete!);
        };

        const fhClose = () => {
            autoDropActive = false;
            if (uploadBar != null && uploadBar.closest(rootElement).length !== 0) {
                if (!errorTimeout) {
                    uploadBar.hide("fast", () => {
                        this.api.focusDefault();
                    });
                    uploadBar.detach();
                } else {
                    closeAfterErrorTimeout = true;
                }
            }
            if (autoUploadBar != null && autoUploadBar.closest(rootElement).length !== 0) {
                autoUploadBar.hide("fast", () => {
                    this.api.focusDefault();
                });
                autoUploadBar.detach();
            }
            if (autoSaveBar != null && autoSaveBar.closest(rootElement).length !== 0) {
                autoSaveBar.hide("fast", () => {
                    this.api.focusDefault();
                });
                autoSaveBar.detach();
            }
        };

        const legacyIframeDownload = (url: string) => {
            const hiddenIFrameID = 'hiddenDownloader' + url;
            let iframe = doc[0].getElementById(hiddenIFrameID) as HTMLIFrameElement;
            if (iframe != null) {
                iframe.parentNode?.removeChild(iframe);
            }
            iframe = doc[0].createElement('iframe');
            iframe.id = hiddenIFrameID;
            iframe.style.display = 'none';
            doc[0].body.appendChild(iframe);
            iframe.src = this.getFileUrl(url);
        }

        const fhDownload = (url: string) => {
            if (isIOS()) {
                const msg = {
                    "title": "${files.downloadLink.download.title}",
                    "message": "${files.downloadLink.download.message}",
                    "buttonMessage": "${files.downloadLink.download.button}"
                };
                displayDownloadLinkDialog(msg, this.getFileUrl(url));
            } else if (this.api.cfg.directSave && typeof (window as any).showSaveFilePicker === 'function') {
                directSave(url);
            } else if (this.api.cfg.openAfterDownload) {
                downloadAndOpen(url);
            } else {
                legacyIframeDownload(url);
            }
        }

        const closeDownloadMessage = () => {
            window.clearTimeout(downloadMessageTimeout);
            downloadMessage.hide();
            downloadMessage.detach();
            this.api.focusDefault();
        }

        const showDownloadMessage = (text: string, fileName: string, open?: () => void) => {
            window.clearTimeout(downloadMessageTimeout);
            if (downloadMessage.closest(rootElement).length === 0) {
                rootElement.append(downloadMessage);
            }
            downloadMessage.find('[data-id="downloadMessageText"]').text(this.api.translate(text));
            // file names are untrusted - text only, never HTML
            downloadMessage.find('[data-id="downloadMessageFile"]').text(fileName);
            const openButton = downloadMessage.find('button[data-id="downloadMessageOpen"]');
            openButton.toggle(open != null).off('click').on('click', () => {
                open?.();
                closeDownloadMessage();
            });
            downloadMessage.find('button[data-id="downloadMessageClose"]').off('click').on('click', closeDownloadMessage);
            downloadMessage.show();
            downloadMessageTimeout = window.setTimeout(closeDownloadMessage, DOWNLOAD_MESSAGE_TIMEOUT);
        }

        /** Hands an already received file to the browser's normal download. */
        const downloadBlob = (blob: Blob, fileName: string) => {
            const anchor = doc[0].createElement('a');
            anchor.href = temporaryUrl(blob);
            anchor.download = fileName;
            anchor.style.display = 'none';
            doc[0].body.appendChild(anchor);
            anchor.click();
            anchor.remove();
        }

        /** False if the browser blocked the new tab. */
        const openInTab = (blob: Blob, type: string) => window.open(temporaryUrl(blob.slice(0, blob.size, type)), '_blank') != null;

        const directSave = async (url: string) => {
            let response: Response;
            try {
                response = await this.fetchFile(url);
            } catch (e) {
                legacyIframeDownload(url);
                return;
            }
            const suggestedName = getFileName(response);
            let handle: any;
            try {
                // needs the user's click to be recent, otherwise NotAllowedError
                handle = await (window as any).showSaveFilePicker({ suggestedName });
            } catch (e: any) {
                if (e?.name === 'AbortError') {
                    // the user cancelled deliberately
                    response.body?.cancel();
                } else {
                    try {
                        downloadBlob(await response.blob(), suggestedName);
                    } catch (e1) {
                        showDownloadMessage('${files.saveFailed}', suggestedName);
                    }
                }
                return;
            }
            try {
                await response.body!.pipeTo(await handle.createWritable());
            } catch (e) {
                console.error('Suramadu: saving the file failed', e);
                showDownloadMessage('${files.saveFailed}', handle.name);
                return;
            }
            const type = getViewableType(handle.name);
            if (type == null) {
                showDownloadMessage('${files.saved}', handle.name);
                return;
            }
            let file: File;
            try {
                file = await handle.getFile();
            } catch (e) {
                showDownloadMessage('${files.saved}', handle.name);
                return;
            }
            const opened = this.api.cfg.openAfterDownload && openInTab(file, type);
            showDownloadMessage('${files.saved}', handle.name, opened ? undefined : () => openInTab(file, type));
        }

        const downloadAndOpen = async (url: string) => {
            let response: Response;
            try {
                response = await this.fetchFile(url);
            } catch (e) {
                legacyIframeDownload(url);
                return;
            }
            const fileName = getFileName(response);
            let blob: Blob;
            try {
                blob = await response.blob();
            } catch (e) {
                console.error('Suramadu: download failed', e);
                showDownloadMessage('${files.saveFailed}', fileName);
                return;
            }
            downloadBlob(blob, fileName);
            const type = getViewableType(fileName);
            if (type != null && !openInTab(blob, type)) {
                showDownloadMessage('${files.downloaded}', fileName, () => openInTab(blob, type));
            }
        }

        const fhLink = (url: string) => {
            if (isIOS()) {
                const msg = {
                    "title": "${files.downloadLink.link.title}",
                    "message": "${files.downloadLink.link.message}",
                    "buttonMessage": "${files.downloadLink.link.button}"
                };
                displayDownloadLinkDialog(msg, url);
            } else {
                window.open(url, '_blank');
            }
        };

        const fhPrint = (url: string) => {
            // The print PDF opens directly and the browser's native PDF viewer renders
            // it (zoom, print, download included). This replaced the bundled pdf.js
            // viewer (print/web/viewer.html), which carried its own CVE tail
            // (CVE-2024-4367 et al.) for no gain on evergreen browsers.
            // Requires the server to serve the PDF with Content-Type: application/pdf
            // and Content-Disposition: inline.
            const finalUrl = this.getFileUrl(url);

            if (isIOS()) {
                const msg = {
                    "title": "${files.downloadLink.print.title}",
                    "message": "${files.downloadLink.print.message}",
                    "buttonMessage": "${files.downloadLink.print.button}"
                };
                displayDownloadLinkDialog(msg, finalUrl);
            } else {
                window.open(finalUrl, '_blank');
            }
        };

        this.holderMap[win.name] = {
            win,
            autoSave: fhAautoSave,
            autoUpload: fhAutoUpload,
            close: fhClose,
            download: fhDownload,
            link: fhLink,
            open: fhOpen,
            print: fhPrint
        };

    }

    private animateShow(element: JQuery<HTMLElement>) {
        element.show('fast', () => {
            const initFocus = element.find(".init-focus");
            if (initFocus.length) {
                initFocus[0].focus();
            }
        });
    }

    private animateHide(element: JQuery<HTMLElement>) {
        element.hide('fast', () => {
            this.api.focusDefault();
        });
    }

    private showOrHide(element: JQuery<HTMLElement>, bool: boolean) {
        if (bool) {
            this.animateShow(element);
        } else {
            this.animateHide(element);
        }
    }

    private filesSelected(files: string[]) {
        this.api.send({
            selected: {
                files
            }
        });
    }

    private sendMessageEvent(message: commonProto.SimpleEventMsgInProto.SimpleEventTypeProto) {
        this.api.sendSimpleEvent({
            type: message
        });
    }

    private getFileUrl(url: string) {
        let baseUrl = this.api.cfg.connectionUrl + url;
        return baseUrl;
    }

    private async fetchFile(url: string) {
        const response = await fetch(this.getFileUrl(url), { credentials: 'same-origin' });
        if (!response.ok || response.body == null) {
            throw new Error('Download failed: ' + response.status);
        }
        return response;
    }

}

function getFileName(response: Response) {
    const disposition = response.headers.get('Content-Disposition') || '';
    const match = /filename\*=(?:UTF-8'')?"?([^";]+)/i.exec(disposition) || /filename="?([^";]+)/i.exec(disposition);
    const name = match != null ? match[1].trim() : 'download';
    try {
        return decodeURIComponent(name);
    } catch (e) {
        return name; // a plain name containing a percent sign
    }
}

function getViewableType(fileName: string): string | undefined {
    const extension = fileName.substring(fileName.lastIndexOf('.') + 1).toLowerCase();
    return VIEWABLE_TYPES.hasOwnProperty(extension) ? VIEWABLE_TYPES[extension] : undefined;
}

function temporaryUrl(blob: Blob) {
    const url = URL.createObjectURL(blob);
    window.setTimeout(() => URL.revokeObjectURL(url), BLOB_URL_LIFETIME);
    return url;
}

function appendOrDetach(element: JQuery<HTMLElement>, parent: JQuery<HTMLElement>, bool: boolean) {
    element.detach();
    if (bool) {
        parent.append(element);
    }
}

function closeDownloadLinkDialog(linkDialog: JQuery<HTMLElement>, rootElement: JQuery<HTMLElement>) {
    if (linkDialog != null && linkDialog.closest(rootElement).length !== 0) {
        linkDialog.hide("fast");
        linkDialog.detach();
    }
}