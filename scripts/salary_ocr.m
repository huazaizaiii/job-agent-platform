#import <Foundation/Foundation.h>
#import <Vision/Vision.h>
#import <ImageIO/ImageIO.h>

int main(void) { @autoreleasepool {
    NSData *input=[[NSFileHandle fileHandleWithStandardInput] readDataToEndOfFile];
    id values=[NSJSONSerialization JSONObjectWithData:input options:0 error:NULL];
    if(![values isKindOfClass:[NSArray class]] || [values count]>50) return 1;
    NSMutableArray *output=[NSMutableArray array];
    for(id value in values) { @autoreleasepool {
        NSDictionary *result=@{@"text":@"",@"confidence":@0};
        if([value isKindOfClass:[NSString class]] && [value length]<200000) {
            NSString *base64=[[value componentsSeparatedByString:@","] lastObject];
            NSData *data=[[NSData alloc] initWithBase64EncodedString:base64 options:0];
            CGImageSourceRef source=data ? CGImageSourceCreateWithData((__bridge CFDataRef)data,NULL) : NULL;
            CGImageRef image=source ? CGImageSourceCreateImageAtIndex(source,0,NULL) : NULL;
            if(image && CGImageGetWidth(image)<=1600 && CGImageGetHeight(image)<=400) {
                VNRecognizeTextRequest *request=[[VNRecognizeTextRequest alloc] init];
                request.recognitionLevel=VNRequestTextRecognitionLevelAccurate;
                request.usesLanguageCorrection=NO;
                request.recognitionLanguages=@[@"zh-Hans",@"en-US"];
                VNImageRequestHandler *handler=[[VNImageRequestHandler alloc] initWithCGImage:image options:@{}];
                NSError *error=nil;
                if([handler performRequests:@[request] error:&error]) {
                    NSMutableArray *texts=[NSMutableArray array];float confidence=1.0;
                    for(VNRecognizedTextObservation *observation in request.results) {
                        VNRecognizedText *candidate=[[observation topCandidates:1] firstObject];
                        if(candidate){[texts addObject:candidate.string];confidence=fminf(confidence,candidate.confidence);}
                    }
                    if(texts.count)result=@{@"text":[texts componentsJoinedByString:@" "],@"confidence":@(confidence)};
                }
            }
            if(image)CGImageRelease(image);if(source)CFRelease(source);
        }
        [output addObject:result];
    }}
    NSData *data=[NSJSONSerialization dataWithJSONObject:output options:0 error:NULL];
    if(!data)return 1;
    [[NSFileHandle fileHandleWithStandardOutput] writeData:data];
    return 0;
}}
